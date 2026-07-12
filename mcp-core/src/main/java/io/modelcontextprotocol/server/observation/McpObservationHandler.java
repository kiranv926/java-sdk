/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.server.observation;

/**
 * Zero third-party dependency Service Provider Interface (SPI) for emitting MCP server
 * observability signals from the SDK dispatch seam. It exposes two families of events:
 *
 * <ul>
 * <li><strong>Operation lifecycle (golden signals)</strong> -
 * {@link #onOperationStart(McpOperationContext)} is invoked once per inbound JSON-RPC
 * request dispatch and returns a {@link Scope} whose {@link Scope#close(String)} is
 * called exactly once on completion. A reference implementation binds this to the
 * OTel/semconv golden signals {@code mcp.server.operation.duration} (a latency histogram,
 * optionally a parented span) and {@code mcp.server.active_operations} (an in-flight
 * up-down gauge).</li>
 * <li><strong>Per-tool-call quality (deterministic, reference-free)</strong> -
 * {@link #onToolCall(McpToolCallObservation)} is invoked once per {@code tools/call}
 * dispatch with a structure-only, immutable snapshot of the deterministic Class-A quality
 * facts (tool resolved, arguments schema-conformant, {@code isError}, empty result,
 * output schema-conformant). These are computed once, at the protocol boundary, with no
 * ground truth and no model call.</li>
 * </ul>
 *
 * <p>
 * This interface is intentionally <strong>zero third-party dependency</strong>: it
 * depends only on the SDK itself (no Micrometer, no OpenTelemetry types leak into
 * {@code mcp-core}). The SDK ships <em>no</em> telemetry implementation and never
 * registers a handler by default - behaviour is unchanged and the dispatch path stays
 * allocation-free unless an application explicitly plugs one in. A reference Micrometer /
 * OpenTelemetry implementation lives in the separate, optional {@code mcp-observation}
 * module.
 *
 * <p>
 * Handlers are invoked on the dispatch path and must be fast and non-blocking; they must
 * never throw on the request's critical path (implementations should swallow and count
 * their own failures). The observation payloads carry <em>structure, not content</em>:
 * argument and result <em>values</em> are never included, so metric cardinality stays
 * bounded and no sensitive data is captured.
 *
 * @author Kiran Kumar Vuyyuru
 * @see McpOperationContext
 * @see McpToolCallObservation
 */
public interface McpObservationHandler {

	/**
	 * Called when a server operation (one inbound JSON-RPC request dispatch) begins,
	 * before the handler runs. The returned {@link Scope} is closed exactly once when the
	 * operation completes (successfully, in error, or on cancellation), letting an
	 * implementation record duration and decrement the in-flight gauge.
	 * @param operation the immutable context of the operation (method name, transport);
	 * never {@code null}
	 * @return a {@link Scope} to close on completion; never {@code null}. The default
	 * returns {@link Scope#NOOP}.
	 */
	default Scope onOperationStart(McpOperationContext operation) {
		return Scope.NOOP;
	}

	/**
	 * Called once per {@code tools/call} dispatch, after the deterministic Class-A
	 * quality facts have been decided, carrying an immutable, structure-only snapshot.
	 * Emitted on every code path that resolves to a tool-call outcome, including the
	 * marquee case where the transport call "succeeds" but the tool returned
	 * {@code isError:true}.
	 * @param observation the immutable observation; never {@code null}
	 */
	default void onToolCall(McpToolCallObservation observation) {
	}

	/**
	 * A handle for an in-flight operation, closed exactly once on completion.
	 */
	interface Scope {

		/**
		 * Closes the scope, signalling the operation has completed.
		 * @param errorType the {@code error.type} label (for example the exception simple
		 * name, a JSON-RPC error code, or {@code "cancelled"}) when the operation did not
		 * complete successfully, or {@code null} on success
		 */
		void close(String errorType);

		/**
		 * A no-op scope: records nothing.
		 */
		Scope NOOP = errorType -> {
		};

	}

	/**
	 * A no-op handler: starts no-op scopes and records no tool-call observations. This is
	 * the default wired into every server, so an application that does not configure a
	 * handler is unchanged and the dispatch path remains allocation-free (implementations
	 * short-circuit on identity comparison with this instance).
	 */
	McpObservationHandler NOOP = new McpObservationHandler() {
		@Override
		public Scope onOperationStart(McpOperationContext operation) {
			return Scope.NOOP;
		}

		@Override
		public void onToolCall(McpToolCallObservation observation) {
		}

		@Override
		public String toString() {
			return "McpObservationHandler.NOOP";
		}
	};

}
