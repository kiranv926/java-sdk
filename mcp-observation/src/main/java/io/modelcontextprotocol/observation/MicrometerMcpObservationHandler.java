/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.observation;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.modelcontextprotocol.server.observation.McpObservationHandler;
import io.modelcontextprotocol.server.observation.McpOperationContext;
import io.modelcontextprotocol.server.observation.McpToolCallObservation;
import io.modelcontextprotocol.util.Assert;

/**
 * Reference {@link McpObservationHandler} that binds the zero-dependency SDK observation
 * SPI to <a href="https://micrometer.io">Micrometer</a>, emitting the MCP observability
 * standard (see {@link McpObservationMetrics}):
 *
 * <ul>
 * <li><strong>F1 golden signals</strong>: {@code mcp.server.operation.duration} (a
 * latency {@link Timer}, per
 * {@code mcp.method.name}/{@code network.transport}/{@code error.type}),
 * {@code mcp.server.active_operations} (an in-flight {@link Gauge} per transport), and
 * {@code mcp.server.tool.calls} (a per-tool counter tagged {@code gen_ai.tool.name} +
 * {@code is_error}, with <strong>bounded</strong> cardinality - arguments are never
 * labels).</li>
 * <li><strong>F2 quality signals</strong>: one counter per deterministic, reference-free
 * Class-A signal ({@code mcp.tool.selection.valid},
 * {@code mcp.tool.arguments.schema_conformant}, {@code mcp.tool.result.is_error},
 * {@code mcp.tool.result.empty}, {@code mcp.tool.output.schema_conformant}), each
 * carrying a bounded {@code gen_ai.tool.name} + pass/fail {@code result} tag so a
 * dashboard can compute the failure rate as {@code fail / (pass + fail)}.</li>
 * </ul>
 *
 * <p>
 * When an {@link ObservationRegistry} is also supplied, each operation additionally opens
 * a Micrometer {@link Observation} named {@code mcp.server}; with a tracing bridge (for
 * example {@code micrometer-tracing-bridge-otel}) on the classpath this yields an
 * OpenTelemetry span parented on the {@code _meta}-extracted context, without
 * {@code mcp-core} depending on any tracing API.
 *
 * <p>
 * This module is <strong>experimental</strong> while the OTel MCP semantic conventions
 * are in {@code Development} status. It is opt-in: no {@link McpObservationHandler} is
 * wired by default, so an application that does not register one sees zero behaviour
 * change and zero cost.
 *
 * @author Kiran Kumar Vuyyuru
 */
public final class MicrometerMcpObservationHandler implements McpObservationHandler {

	private static final String UNKNOWN_TRANSPORT = "unknown";

	private static final String NO_ERROR = "none";

	private final MeterRegistry meterRegistry;

	private final ObservationRegistry observationRegistry;

	private final ConcurrentMap<String, AtomicLong> activeByTransport = new ConcurrentHashMap<>();

	/**
	 * Creates a metrics-only handler (golden-signal metrics + quality counters, no
	 * spans).
	 * @param meterRegistry the Micrometer meter registry to publish to; must not be null
	 */
	public MicrometerMcpObservationHandler(MeterRegistry meterRegistry) {
		this(meterRegistry, null);
	}

	/**
	 * Creates a handler that publishes metrics and, when {@code observationRegistry} is
	 * non-null, opens an {@link Observation} per operation for span/trace export.
	 * @param meterRegistry the Micrometer meter registry to publish to; must not be null
	 * @param observationRegistry the observation registry for spans, or {@code null} for
	 * metrics only
	 */
	public MicrometerMcpObservationHandler(MeterRegistry meterRegistry, ObservationRegistry observationRegistry) {
		Assert.notNull(meterRegistry, "meterRegistry must not be null");
		this.meterRegistry = meterRegistry;
		this.observationRegistry = observationRegistry;
	}

	@Override
	public Scope onOperationStart(McpOperationContext operation) {
		String transport = (operation.transport() != null) ? operation.transport() : UNKNOWN_TRANSPORT;
		AtomicLong active = this.activeByTransport.computeIfAbsent(transport, this::registerActiveGauge);
		active.incrementAndGet();
		long startNanos = System.nanoTime();

		Observation observation = null;
		if (this.observationRegistry != null) {
			observation = Observation.createNotStarted(McpObservationMetrics.SERVER_SPAN, this.observationRegistry)
				.lowCardinalityKeyValue(McpObservationMetrics.TAG_METHOD_NAME, operation.method())
				.lowCardinalityKeyValue(McpObservationMetrics.TAG_TRANSPORT, transport)
				.start();
		}
		Observation startedObservation = observation;

		return errorType -> {
			active.decrementAndGet();
			String errorTag = (errorType != null) ? errorType : NO_ERROR;
			Timer.builder(McpObservationMetrics.SERVER_OPERATION_DURATION)
				.tag(McpObservationMetrics.TAG_METHOD_NAME, operation.method())
				.tag(McpObservationMetrics.TAG_TRANSPORT, transport)
				.tag(McpObservationMetrics.TAG_ERROR_TYPE, errorTag)
				.register(this.meterRegistry)
				.record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
			if (startedObservation != null) {
				startedObservation.lowCardinalityKeyValue(McpObservationMetrics.TAG_ERROR_TYPE, errorTag);
				startedObservation.stop();
			}
		};
	}

	@Override
	public void onToolCall(McpToolCallObservation obs) {
		String tool = obs.toolName();

		// F1: per-tool call counter (bounded: tool name + is_error only).
		this.meterRegistry
			.counter(McpObservationMetrics.SERVER_TOOL_CALLS, McpObservationMetrics.TAG_TOOL_NAME, tool,
					McpObservationMetrics.TAG_IS_ERROR, Boolean.toString(obs.resultIsError()))
			.increment();

		// F2: deterministic, reference-free quality signals (pass/fail counters).
		quality(McpObservationMetrics.TOOL_SELECTION_VALID, tool, obs.toolResolved() ? "valid" : "invalid");
		quality(McpObservationMetrics.TOOL_ARGUMENTS_SCHEMA_CONFORMANT, tool,
				obs.argumentsSchemaConformant() ? "conformant" : "nonconformant");
		quality(McpObservationMetrics.TOOL_RESULT_IS_ERROR, tool, obs.resultIsError() ? "error" : "ok");
		quality(McpObservationMetrics.TOOL_RESULT_EMPTY, tool, obs.resultEmpty() ? "empty" : "nonempty");
		quality(McpObservationMetrics.TOOL_OUTPUT_SCHEMA_CONFORMANT, tool,
				obs.outputSchemaConformant() ? "conformant" : "nonconformant");
	}

	private void quality(String metric, String tool, String result) {
		this.meterRegistry
			.counter(metric, McpObservationMetrics.TAG_TOOL_NAME, tool, McpObservationMetrics.TAG_RESULT, result)
			.increment();
	}

	private AtomicLong registerActiveGauge(String transport) {
		AtomicLong counter = new AtomicLong();
		Gauge.builder(McpObservationMetrics.SERVER_ACTIVE_OPERATIONS, counter, AtomicLong::doubleValue)
			.tag(McpObservationMetrics.TAG_TRANSPORT, transport)
			.register(this.meterRegistry);
		return counter;
	}

}
