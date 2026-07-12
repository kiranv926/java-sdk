/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.observation;

import java.time.Duration;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.server.observation.McpObservationHandler;
import io.modelcontextprotocol.server.observation.McpOperationContext;
import io.modelcontextprotocol.server.observation.McpToolCallObservation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link MicrometerMcpObservationHandler}: asserts each F1 golden signal
 * and each F2 deterministic quality signal is emitted with the exact standard name and
 * bounded label set, straight against a {@link SimpleMeterRegistry}.
 *
 * @author Kiran Kumar Vuyyuru
 */
class MicrometerMcpObservationHandlerTests {

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

	private final MicrometerMcpObservationHandler handler = new MicrometerMcpObservationHandler(registry);

	private double counter(String name, String... tags) {
		Counter c = registry.find(name).tags(tags).counter();
		return (c != null) ? c.count() : 0.0;
	}

	// ---- F1 golden signals ----

	@Test
	void operationLifecycleRecordsDurationAndActiveGauge() {
		McpObservationHandler.Scope scope = handler
			.onOperationStart(new McpOperationContext("tools/call", "StreamableHttp"));

		// In-flight gauge is up while the operation runs.
		assertThat(registry.get(McpObservationMetrics.SERVER_ACTIVE_OPERATIONS)
			.tag(McpObservationMetrics.TAG_TRANSPORT, "StreamableHttp")
			.gauge()
			.value()).isEqualTo(1.0);

		scope.close(null);

		// Gauge back to zero, duration histogram recorded once with error.type=none.
		assertThat(registry.get(McpObservationMetrics.SERVER_ACTIVE_OPERATIONS).gauge().value()).isEqualTo(0.0);
		assertThat(registry.get(McpObservationMetrics.SERVER_OPERATION_DURATION)
			.tag(McpObservationMetrics.TAG_METHOD_NAME, "tools/call")
			.tag(McpObservationMetrics.TAG_TRANSPORT, "StreamableHttp")
			.tag(McpObservationMetrics.TAG_ERROR_TYPE, "none")
			.timer()
			.count()).isEqualTo(1L);
	}

	@Test
	void operationErrorIsTaggedWithErrorType() {
		handler.onOperationStart(new McpOperationContext("resources/read", "Stdio")).close("McpError");

		assertThat(registry.get(McpObservationMetrics.SERVER_OPERATION_DURATION)
			.tag(McpObservationMetrics.TAG_ERROR_TYPE, "McpError")
			.timer()
			.count()).isEqualTo(1L);
	}

	@Test
	void toolCallCounterIsTaggedByToolNameAndIsError() {
		handler.onToolCall(pass("weather"));

		assertThat(counter(McpObservationMetrics.SERVER_TOOL_CALLS, McpObservationMetrics.TAG_TOOL_NAME, "weather",
				McpObservationMetrics.TAG_IS_ERROR, "false"))
			.isEqualTo(1.0);
	}

	// ---- F2 deterministic, reference-free quality signals ----

	@Test
	void marqueeIsErrorBehindSuccessfulCallIsCounted() {
		// tool resolved, args ok, but the CallToolResult carried isError:true
		handler.onToolCall(new McpToolCallObservation("boom", true, true, true, false, true, Duration.ofMillis(1)));

		assertThat(counter(McpObservationMetrics.TOOL_RESULT_IS_ERROR, McpObservationMetrics.TAG_TOOL_NAME, "boom",
				McpObservationMetrics.TAG_RESULT, "error"))
			.isEqualTo(1.0);
		// and it is reflected in the tool.calls is_error dimension too
		assertThat(counter(McpObservationMetrics.SERVER_TOOL_CALLS, McpObservationMetrics.TAG_TOOL_NAME, "boom",
				McpObservationMetrics.TAG_IS_ERROR, "true"))
			.isEqualTo(1.0);
	}

	@Test
	void invalidToolSelectionIsCounted() {
		handler.onToolCall(McpToolCallObservation.unresolved("ghost", Duration.ofMillis(1)));

		assertThat(counter(McpObservationMetrics.TOOL_SELECTION_VALID, McpObservationMetrics.TAG_TOOL_NAME, "ghost",
				McpObservationMetrics.TAG_RESULT, "invalid"))
			.isEqualTo(1.0);
	}

	@Test
	void argumentNonConformanceIsCounted() {
		handler.onToolCall(new McpToolCallObservation("weather", true, false, true, false, true, Duration.ofMillis(1)));

		assertThat(counter(McpObservationMetrics.TOOL_ARGUMENTS_SCHEMA_CONFORMANT, McpObservationMetrics.TAG_TOOL_NAME,
				"weather", McpObservationMetrics.TAG_RESULT, "nonconformant"))
			.isEqualTo(1.0);
	}

	@Test
	void emptyAndOutputNonConformantResultsAreCounted() {
		handler.onToolCall(new McpToolCallObservation("empty", true, true, false, true, false, Duration.ofMillis(1)));

		assertThat(counter(McpObservationMetrics.TOOL_RESULT_EMPTY, McpObservationMetrics.TAG_TOOL_NAME, "empty",
				McpObservationMetrics.TAG_RESULT, "empty"))
			.isEqualTo(1.0);
		assertThat(counter(McpObservationMetrics.TOOL_OUTPUT_SCHEMA_CONFORMANT, McpObservationMetrics.TAG_TOOL_NAME,
				"empty", McpObservationMetrics.TAG_RESULT, "nonconformant"))
			.isEqualTo(1.0);
	}

	// ---- bounded cardinality: tool name yes, arguments never ----

	@Test
	void argumentsAreNeverEmittedAsLabels() {
		handler.onToolCall(pass("weather"));

		registry.get(McpObservationMetrics.SERVER_TOOL_CALLS)
			.counter()
			.getId()
			.getTags()
			.forEach(tag -> assertThat(tag.getKey())
				.as("tool.calls must only carry bounded labels, never argument values")
				.isIn(McpObservationMetrics.TAG_TOOL_NAME, McpObservationMetrics.TAG_IS_ERROR));
	}

	private static McpToolCallObservation pass(String tool) {
		return new McpToolCallObservation(tool, true, true, false, false, true, Duration.ofMillis(1));
	}

}
