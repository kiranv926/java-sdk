/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.observation;

/**
 * The normative metric, span and attribute names of the MCP observability standard (L1),
 * as emitted by {@link MicrometerMcpObservationHandler}. Centralising them here makes the
 * vocabulary a single, reviewable source of truth that the portable dashboards/alerts
 * bundle keys off - the same names on any conforming deployment.
 *
 * <p>
 * Names follow the OpenTelemetry GenAI/MCP semantic conventions where those exist and are
 * correct; extensions carry the {@code mcp.*} prefix. When exported through a
 * dots-to-underscores backend (for example Prometheus), {@code mcp.server.tool.calls}
 * surfaces as {@code mcp_server_tool_calls_total} and
 * {@code mcp.server.operation.duration} as {@code mcp_server_operation_duration_seconds}.
 *
 * @author Kiran Kumar Vuyyuru
 */
public final class McpObservationMetrics {

	private McpObservationMetrics() {
	}

	// ---- F1: golden signals (operation RED + saturation) ----

	/**
	 * Server operation latency histogram (semconv). The golden latency signal; rate and
	 * error-rate derive from its count and {@code error.type} dimension. Unit: seconds.
	 */
	public static final String SERVER_OPERATION_DURATION = "mcp.server.operation.duration";

	/**
	 * In-flight server operations up-down gauge (stateless-era saturation signal that
	 * replaces the removed session-count). Dimension: {@code network.transport}.
	 */
	public static final String SERVER_ACTIVE_OPERATIONS = "mcp.server.active_operations";

	/**
	 * Per-tool call counter. Dimensions: {@code gen_ai.tool.name} (bounded by the tool
	 * catalog) and {@code is_error} (the {@code CallToolResult.isError} protocol flag).
	 * Tool <em>arguments</em> are never labels.
	 */
	public static final String SERVER_TOOL_CALLS = "mcp.server.tool.calls";

	/** Server span name (semconv), rendered {@code {mcp.method.name} {target}}. */
	public static final String SERVER_SPAN = "mcp.server";

	// ---- F2: deterministic, reference-free tool-interaction quality signals ----

	/** Called tool name resolved to a registered tool. Outcome tag {@code result}. */
	public static final String TOOL_SELECTION_VALID = "mcp.tool.selection.valid";

	/** Arguments validated against the tool's {@code inputSchema}. */
	public static final String TOOL_ARGUMENTS_SCHEMA_CONFORMANT = "mcp.tool.arguments.schema_conformant";

	/** {@code CallToolResult.isError == true} behind a successful transport response. */
	public static final String TOOL_RESULT_IS_ERROR = "mcp.tool.result.is_error";

	/** Non-error result with no content and no structured content. */
	public static final String TOOL_RESULT_EMPTY = "mcp.tool.result.empty";

	/** Structured output conformed to the declared {@code outputSchema}. */
	public static final String TOOL_OUTPUT_SCHEMA_CONFORMANT = "mcp.tool.output.schema_conformant";

	// ---- Attribute / tag keys ----

	/** {@code gen_ai.tool.name} - bounded by the server's tool catalog. */
	public static final String TAG_TOOL_NAME = "gen_ai.tool.name";

	/** {@code mcp.method.name} - one of the fixed MCP method names. */
	public static final String TAG_METHOD_NAME = "mcp.method.name";

	/** {@code network.transport}. */
	public static final String TAG_TRANSPORT = "network.transport";

	/** {@code error.type} - {@code "none"} on success. */
	public static final String TAG_ERROR_TYPE = "error.type";

	/**
	 * {@code is_error} - the {@code CallToolResult.isError} flag,
	 * {@code "true"}/{@code "false"}.
	 */
	public static final String TAG_IS_ERROR = "is_error";

	/** {@code result} - the per-signal pass/fail outcome tag on the quality counters. */
	public static final String TAG_RESULT = "result";

}
