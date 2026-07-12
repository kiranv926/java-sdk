/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.server.observation;

/**
 * Immutable context describing a single server operation (one inbound JSON-RPC request
 * dispatch), passed to
 * {@link McpObservationHandler#onOperationStart(McpOperationContext)}.
 *
 * <p>
 * Both fields are bounded-cardinality by design: {@code method} is one of the fixed MCP
 * method names (for example {@code tools/call}, {@code tools/list},
 * {@code resources/read}) and {@code transport} is a low-cardinality transport
 * identifier. They are safe to use as metric/span dimensions ({@code mcp.method.name},
 * {@code network.transport} in the OTel semconv). Request arguments are deliberately
 * absent - they are never dimensions.
 *
 * @param method the MCP method name, for example {@code "tools/call"}; never {@code null}
 * @param transport a low-cardinality identifier of the transport handling the request
 * (for example the transport provider's simple class name), or {@code null} if unknown
 * @author Kiran Kumar Vuyyuru
 */
public record McpOperationContext(String method, String transport) {
}
