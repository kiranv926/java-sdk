/*
 * Copyright 2025-2025 the original author or authors.
 */

package io.modelcontextprotocol.client.transport;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse.ResponseInfo;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.code_intelligence.jazzer.junit.FuzzTest;
import io.modelcontextprotocol.client.transport.ResponseSubscribers.ResponseEvent;
import io.modelcontextprotocol.client.transport.ResponseSubscribers.SseLineSubscriber;
import io.modelcontextprotocol.spec.McpTransportException;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fuzz harness for the Server-Sent-Events line parser in
 * {@link ResponseSubscribers.SseLineSubscriber} — the code that turns a streaming HTTP
 * response body from an MCP server into {@code data:/event:/id:} events on the client.
 * This is a hostile MCP <em>server</em> → client surface, and it has a real regression
 * history: issue #1047 / #685, where the parser rejected otherwise-valid streams (e.g.
 * {@code retry:} lines) with an {@code McpTransportException}. This harness lives in the
 * {@code io.modelcontextprotocol.client.transport} package on purpose so it can drive the
 * package-private subscriber directly.
 *
 * <p>
 * <b>Invariant under test:</b> for ANY byte stream fed line-by-line into the SSE
 * subscriber, the parser must terminate and surface at most a single
 * {@link McpTransportException} error signal (its one documented failure mode: "Invalid
 * SSE response"). It must never (a) hang, (b) surface any other {@link Throwable} type
 * (an NPE, {@code StackOverflowError}, catastrophic-regex hang, etc.), or (c) let an
 * unchecked exception escape the reactive pipeline. Emitting zero or more well-formed
 * events is always acceptable.
 *
 * <p>
 * Runs deterministically over the checked-in seed corpus (which includes the #1047
 * {@code retry:} reproducer and comment lines) under {@code ./mvnw test}. Set
 * {@code JAZZER_FUZZ=1} to search.
 */
class SseLineParserFuzzTest {

	private static final ResponseInfo RESPONSE_INFO = new ResponseInfo() {
		@Override
		public int statusCode() {
			return 200;
		}

		@Override
		public HttpHeaders headers() {
			return HttpHeaders.of(Map.of(), (k, v) -> true);
		}

		@Override
		public HttpClient.Version version() {
			return HttpClient.Version.HTTP_1_1;
		}
	};

	@FuzzTest(maxDuration = "10s")
	void sseParsingNeverCrashesOrHangs(byte[] data) {
		if (data == null) {
			return;
		}
		String body = new String(data, StandardCharsets.UTF_8);
		// The JDK HttpClient line subscriber splits the body on line boundaries before
		// handing
		// individual lines to the subscriber; mirror that here.
		String[] lines = body.split("\n", -1);

		AtomicReference<Throwable> error = new AtomicReference<>();
		List<ResponseEvent> events = new ArrayList<>();

		try {
			Flux.<ResponseEvent>create(sink -> {
				SseLineSubscriber parser = new SseLineSubscriber(RESPONSE_INFO, sink);
				Flux.fromArray(lines).subscribe(parser);
			}).subscribe(events::add, error::set, () -> {
			});
		}
		catch (McpTransportException expected) {
			// The documented rejection path for a line that is not a recognised SSE
			// field.
			return;
		}

		Throwable surfaced = error.get();
		if (surfaced != null && !(surfaced instanceof McpTransportException)) {
			throw new AssertionError("SSE parser surfaced an unexpected error type: " + surfaced, surfaced);
		}
	}

	/**
	 * Positive control: a minimal well-formed SSE {@code data:} event followed by a blank
	 * line must parse into exactly one event carrying the payload.
	 */
	@Test
	void wellFormedDataEventParses() {
		String[] lines = { "data: {\"jsonrpc\":\"2.0\"}", "" };

		AtomicReference<Throwable> error = new AtomicReference<>();
		List<ResponseEvent> events = new ArrayList<>();
		Flux.<ResponseEvent>create(sink -> {
			SseLineSubscriber parser = new SseLineSubscriber(RESPONSE_INFO, sink);
			Flux.fromArray(lines).subscribe(parser);
		}).subscribe(events::add, error::set, () -> {
		});

		assertThat(error.get()).isNull();
		assertThat(events).hasSize(1);
	}

}
