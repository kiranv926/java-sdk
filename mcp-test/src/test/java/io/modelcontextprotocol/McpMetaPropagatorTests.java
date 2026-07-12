/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import io.modelcontextprotocol.common.McpMetaPropagator;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.server.McpInitRequestHandler;
import io.modelcontextprotocol.server.McpNotificationHandler;
import io.modelcontextprotocol.server.McpRequestHandler;
import io.modelcontextprotocol.spec.McpClientSession;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.MetaKeys;
import io.modelcontextprotocol.spec.McpServerSession;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for the {@link McpMetaPropagator} SPI and its wiring into
 * {@link McpClientSession} (client inject) and {@link McpServerSession} (server extract).
 *
 * @author Kiran Kumar Vuyyuru
 */
class McpMetaPropagatorTests {

	private static final Duration TIMEOUT = Duration.ofSeconds(5);

	private static final TypeRef<Object> OBJECT_TYPE = new TypeRef<>() {
	};

	private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

	// A Reactor-context key an extract() implementation writes the resumed trace under.
	private static final String CTX_KEY = "test.resumed.traceparent";

	// ---------------------------------------------------------------------
	// SPI contract
	// ---------------------------------------------------------------------

	@Test
	void noopInjectsNothingAndLeavesContextUntouched() {
		Context ctx = Context.of("k", "v");
		assertThat(McpMetaPropagator.NOOP.inject("tools/call", ctx)).isEmpty();
		assertThat(McpMetaPropagator.NOOP.extract("tools/call", Map.of(MetaKeys.TRACEPARENT, TRACEPARENT), ctx))
			.isSameAs(ctx);
	}

	@Test
	void mergeMetaFillsAbsentKeysAndKeepsApplicationKeys() {
		// No injected entries -> the current meta is returned unchanged (no allocation).
		Map<String, Object> current = Map.of("userKey", "userVal");
		assertThat(McpMetaPropagator.mergeMeta(current, Map.of())).isSameAs(current);

		// Injected entries are merged into a fresh map; application keys win on conflict.
		Map<String, Object> withUserTrace = Map.of("userKey", "userVal", MetaKeys.TRACEPARENT, "user-supplied");
		Map<String, Object> merged = McpMetaPropagator.mergeMeta(withUserTrace,
				Map.of(MetaKeys.TRACEPARENT, TRACEPARENT, MetaKeys.BAGGAGE, "team=obs"));
		assertThat(merged).containsEntry("userKey", "userVal")
			.containsEntry(MetaKeys.TRACEPARENT, "user-supplied") // application value
																	// wins
			.containsEntry(MetaKeys.BAGGAGE, "team=obs"); // injected value fills the gap

		// A null current meta yields a new map holding only the injected entries.
		assertThat(McpMetaPropagator.mergeMeta(null, Map.of(MetaKeys.TRACEPARENT, TRACEPARENT)))
			.containsExactlyEntriesOf(Map.of(MetaKeys.TRACEPARENT, TRACEPARENT));
	}

	// ---------------------------------------------------------------------
	// Client inject
	// ---------------------------------------------------------------------

	@Test
	void clientInjectMergesTraceContextIntoOutgoingMetaPreservingUserKeys() {
		MockMcpClientTransport transport = new MockMcpClientTransport();
		McpMetaPropagator propagator = injecting(Map.of(MetaKeys.TRACEPARENT, TRACEPARENT));
		McpClientSession session = new McpClientSession(TIMEOUT, transport, Map.of(), Map.of(), mono -> mono,
				propagator);

		CallToolRequest request = CallToolRequest.builder("weather").meta(Map.of("userKey", "userVal")).build();
		Disposable d = session.sendRequest(McpSchema.METHOD_TOOLS_CALL, request, OBJECT_TYPE).subscribe(v -> {
		}, e -> {
		});

		JSONRPCRequest sent = transport.getLastSentMessageAsRequest();
		assertThat(sent.method()).isEqualTo(McpSchema.METHOD_TOOLS_CALL);
		@SuppressWarnings("unchecked")
		Map<String, Object> params = (Map<String, Object>) sent.params();
		@SuppressWarnings("unchecked")
		Map<String, Object> meta = (Map<String, Object>) params.get(MetaKeys.META_FIELD);
		assertThat(meta).containsEntry(MetaKeys.TRACEPARENT, TRACEPARENT) // injected
			.containsEntry("userKey", "userVal"); // preserved alongside
		// The application payload survived the record -> map rebuild.
		assertThat(params).containsEntry("name", "weather");

		d.dispose();
		session.close();
	}

	@Test
	void clientWithoutPropagatorLeavesParamsUntouchedAndAllocationFree() {
		MockMcpClientTransport transport = new MockMcpClientTransport();
		// 5-arg constructor -> NOOP propagator.
		McpClientSession session = new McpClientSession(TIMEOUT, transport, Map.of(), Map.of(), mono -> mono);

		CallToolRequest request = CallToolRequest.builder("weather").build();
		Disposable d = session.sendRequest(McpSchema.METHOD_TOOLS_CALL, request, OBJECT_TYPE).subscribe(v -> {
		}, e -> {
		});

		JSONRPCRequest sent = transport.getLastSentMessageAsRequest();
		// The exact same immutable record instance is forwarded: no conversion, no _meta
		// added.
		assertThat(sent.params()).isSameAs(request);
		assertThat(request.meta()).isNull();

		d.dispose();
		session.close();
	}

	// ---------------------------------------------------------------------
	// Server extract (round-trip: the _meta a client would send is surfaced to the
	// handler)
	// ---------------------------------------------------------------------

	@Test
	void serverExtractSurfacesTraceContextIntoHandlerContext() {
		MockMcpServerTransport transport = new MockMcpServerTransport();
		RecordingExtractPropagator propagator = new RecordingExtractPropagator();

		AtomicReference<String> handlerSawTraceparent = new AtomicReference<>();
		McpRequestHandler<Object> toolHandler = (exchange, params) -> Mono
			.deferContextual(c -> Mono.fromSupplier(() -> {
				handlerSawTraceparent.set(c.getOrDefault(CTX_KEY, null));
				return Map.of();
			}));

		McpInitRequestHandler initHandler = req -> Mono.empty();
		McpServerSession session = new McpServerSession("session-1", TIMEOUT, transport, initHandler,
				Map.<String, McpRequestHandler<?>>of(McpSchema.METHOD_TOOLS_CALL, toolHandler),
				Map.<String, McpNotificationHandler>of(), Mono::empty, null, propagator);

		// Establish the exchange the way the lifecycle does (client -> initialized).
		session.handle(new JSONRPCNotification(McpSchema.METHOD_NOTIFICATION_INITIALIZED, null)).block(TIMEOUT);

		// An inbound tools/call carrying trace context in _meta (as a real client would
		// serialize it).
		Map<String, Object> params = Map.of("name", "weather", MetaKeys.META_FIELD,
				Map.of(MetaKeys.TRACEPARENT, TRACEPARENT));
		StepVerifier.create(session.handle(new JSONRPCRequest(McpSchema.METHOD_TOOLS_CALL, "req-1", params)))
			.verifyComplete();

		// extract() ran on the dispatch path with the request method and _meta ...
		assertThat(propagator.lastMethod).isEqualTo(McpSchema.METHOD_TOOLS_CALL);
		assertThat(propagator.lastMeta).containsEntry(MetaKeys.TRACEPARENT, TRACEPARENT);
		// ... and the handler observed the resumed value via the enriched Reactor
		// context.
		assertThat(handlerSawTraceparent.get()).isEqualTo(TRACEPARENT);
	}

	// ---------------------------------------------------------------------
	// Helpers
	// ---------------------------------------------------------------------

	private static McpMetaPropagator injecting(Map<String, String> entries) {
		return new McpMetaPropagator() {
			@Override
			public Map<String, String> inject(String method, ContextView context) {
				return entries;
			}

			@Override
			public Context extract(String method, Map<String, Object> meta, Context context) {
				return context;
			}
		};
	}

	private static final class RecordingExtractPropagator implements McpMetaPropagator {

		volatile String lastMethod;

		volatile Map<String, Object> lastMeta;

		@Override
		public Map<String, String> inject(String method, ContextView context) {
			return Map.of();
		}

		@Override
		public Context extract(String method, Map<String, Object> meta, Context context) {
			this.lastMethod = method;
			this.lastMeta = meta;
			Object traceparent = meta.get(MetaKeys.TRACEPARENT);
			return (traceparent != null) ? context.put(CTX_KEY, traceparent) : context;
		}

	}

}
