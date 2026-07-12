/*
 * Copyright 2024-2025 the original author or authors.
 */

package io.modelcontextprotocol.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import reactor.util.context.Context;
import reactor.util.context.ContextView;

/**
 * Service Provider Interface (SPI) for propagating cross-cutting context - most notably
 * <a href="https://www.w3.org/TR/trace-context/">W3C trace context</a> and
 * <a href="https://www.w3.org/TR/baggage/">baggage</a> as reserved by
 * <a href="https://modelcontextprotocol.io/seps/414-request-meta">SEP-414</a> - across
 * the MCP request/response boundary via the {@code _meta} field of outgoing and incoming
 * messages.
 *
 * <p>
 * This interface is intentionally <strong>zero third-party dependency</strong>: it
 * depends only on the SDK and Project Reactor (which the SDK already uses as its reactive
 * core). The SDK ships <em>no</em> telemetry implementation and never registers a
 * propagator by default - behaviour is unchanged unless an application explicitly plugs
 * one in. A reference OpenTelemetry / Micrometer implementation is expected to live in a
 * separate, optional module (see the observability RFC), keeping the {@code _meta}
 * passthrough stance documented in the SDK README intact.
 *
 * <p>
 * The two halves mirror the shape of a W3C {@code TextMapPropagator} but are SDK-native:
 * <ul>
 * <li>{@link #inject(String, ContextView)} runs on the <em>send</em> path (client
 * requests and notifications, and server-initiated requests). The returned entries are
 * merged into the outgoing message's {@code _meta} without clobbering any
 * application-supplied keys - explicit per-request {@code _meta} values always win.</li>
 * <li>{@link #extract(String, Map, Context)} runs on the <em>dispatch</em> path, before
 * an inbound handler is invoked. Implementations read the reserved keys (see
 * {@link io.modelcontextprotocol.spec.McpSchema.MetaKeys}) from the incoming
 * {@code _meta} and enrich the Reactor {@link Context} in which the handler is subscribed
 * (for example by placing a resumed trace context under a well-known key), so handlers
 * and observations can read it.</li>
 * </ul>
 *
 * @author Kiran Kumar Vuyyuru
 * @see io.modelcontextprotocol.spec.McpSchema.MetaKeys
 */
public interface McpMetaPropagator {

	/**
	 * Called before an outgoing request or notification is sent, giving the propagator
	 * the chance to serialize the current context (e.g. the active trace) into
	 * {@code _meta} entries.
	 * @param method the MCP method name, e.g. {@code "tools/call"}
	 * @param context the Reactor {@link ContextView} of the subscriber issuing the
	 * message, where reactive context propagation (Micrometer / OpenTelemetry) surfaces
	 * the active scope
	 * @return a map of {@code _meta} entries to merge into the outgoing message; never
	 * {@code null}. An empty map means "inject nothing" and keeps the send path
	 * allocation-free.
	 */
	Map<String, String> inject(String method, ContextView context);

	/**
	 * Called when an incoming request or notification is dispatched, before the handler
	 * is invoked, giving the propagator the chance to resume context (e.g. a parent
	 * trace) from the incoming {@code _meta}.
	 * @param method the MCP method name, e.g. {@code "tools/call"}
	 * @param meta the {@code _meta} map of the incoming message; may be empty but never
	 * {@code null}
	 * @param context the Reactor {@link Context} the handler will be subscribed in
	 * @return the (possibly enriched) Reactor {@link Context} to dispatch the handler in;
	 * implementations that add nothing must return {@code context} unchanged
	 */
	Context extract(String method, Map<String, Object> meta, Context context);

	/**
	 * A no-op propagator: injects no {@code _meta} entries and leaves the Reactor context
	 * untouched. This is the default wired into every client and server session, so the
	 * behaviour of an application that does not configure a propagator is unchanged and
	 * the send/dispatch paths remain allocation-free (implementations short-circuit on
	 * identity comparison with this instance).
	 */
	McpMetaPropagator NOOP = new McpMetaPropagator() {
		@Override
		public Map<String, String> inject(String method, ContextView context) {
			return Collections.emptyMap();
		}

		@Override
		public Context extract(String method, Map<String, Object> meta, Context context) {
			return context;
		}

		@Override
		public String toString() {
			return "McpMetaPropagator.NOOP";
		}
	};

	/**
	 * Merges propagator-injected entries into an existing {@code _meta} map, preserving
	 * any application-supplied keys (explicit per-request values take precedence over
	 * injected ones). The inputs are not mutated; a new map is returned only when there
	 * is something to inject.
	 * @param currentMeta the message's current {@code _meta} contents, or {@code null} if
	 * absent
	 * @param injected the entries returned by {@link #inject(String, ContextView)}
	 * @return {@code currentMeta} unchanged when {@code injected} is empty, otherwise a
	 * new merged map
	 */
	static Map<String, Object> mergeMeta(Map<String, Object> currentMeta, Map<String, String> injected) {
		if (injected == null || injected.isEmpty()) {
			return currentMeta;
		}
		Map<String, Object> merged = (currentMeta == null) ? new LinkedHashMap<>() : new LinkedHashMap<>(currentMeta);
		for (Map.Entry<String, String> entry : injected.entrySet()) {
			// Application-supplied keys win: only fill in absent keys.
			merged.putIfAbsent(entry.getKey(), entry.getValue());
		}
		return merged;
	}

}
