/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.server.observation;

import java.time.Duration;

/**
 * Immutable, structure-only snapshot of the deterministic, reference-free quality facts
 * decided for a single {@code tools/call} dispatch, passed to
 * {@link McpObservationHandler#onToolCall(McpToolCallObservation)}.
 *
 * <p>
 * Every field is a Class-A signal: computable from one {@code CallToolRequest}, the tool
 * registry and the returned {@code CallToolResult} at the moment of dispatch, with no
 * ground truth and no model call. The observation carries no argument or result
 * <em>values</em> - only booleans and a duration - so it is privacy-safe and keeps metric
 * cardinality bounded (the only high-value label, the tool name, is bounded by the
 * server's tool catalog).
 *
 * @param toolName the requested tool name (bounded by the server's tool catalog; safe as
 * a {@code gen_ai.tool.name} label); never {@code null}
 * @param toolResolved {@code mcp.tool.selection.valid}: the requested tool name resolved
 * to a registered tool
 * @param argumentsSchemaConformant {@code mcp.tool.arguments.schema_conformant}: the
 * arguments validated against the tool's {@code inputSchema} (also {@code true} when
 * validation is disabled or the tool declares no input schema)
 * @param resultIsError {@code mcp.tool.result.is_error}: the returned
 * {@code CallToolResult.isError == true} - the application-level error that hides behind
 * a successful (HTTP 200 / JSON-RPC non-error) transport response
 * @param resultEmpty {@code mcp.tool.result.empty}: a non-error result carried neither
 * content nor structured content (a useless-result proxy)
 * @param outputSchemaConformant {@code mcp.tool.output.schema_conformant}: the structured
 * output conformed to the tool's declared {@code outputSchema} (also {@code true} when
 * the tool declares no output schema)
 * @param duration wall-clock duration measured at the dispatch seam from request decode
 * to result (or to the deterministic failure); never {@code null}
 * @author Kiran Kumar Vuyyuru
 */
public record McpToolCallObservation(String toolName, boolean toolResolved, boolean argumentsSchemaConformant,
		boolean resultIsError, boolean resultEmpty, boolean outputSchemaConformant, Duration duration) {

	/**
	 * Observation for a {@code tools/call} that named a tool absent from the registry
	 * ({@code mcp.tool.selection.valid == false}). By convention the remaining
	 * argument/result facts are reported as not-conformant / error, since no valid tool
	 * dispatch occurred.
	 * @param toolName the (unresolved) requested tool name
	 * @param duration the time spent up to the resolution failure
	 * @return an observation with {@code toolResolved == false}
	 */
	public static McpToolCallObservation unresolved(String toolName, Duration duration) {
		return new McpToolCallObservation(toolName, false, false, true, false, true, duration);
	}

}
