/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.client.transport;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.client.transport.ResponseSubscribers.ResponseEvent;
import io.modelcontextprotocol.client.transport.ResponseSubscribers.SseResponseEvent;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

/**
 * Tests for {@link ResponseSubscribers} SSE line parsing.
 */
class ResponseSubscribersTests {

	private static HttpResponse.ResponseInfo responseInfo(int statusCode) {
		return new HttpResponse.ResponseInfo() {

			@Override
			public int statusCode() {
				return statusCode;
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
	}

	private List<ResponseEvent> parse(List<String> lines) {
		return Flux
			.<ResponseEvent>create(sink -> Flux.fromIterable(lines)
				.subscribe(new ResponseSubscribers.SseLineSubscriber(responseInfo(200), sink)))
			.collectList()
			.block(Duration.ofSeconds(5));
	}

	@Test
	void retryFieldDoesNotErrorTheStreamAndIsParsed() {
		List<ResponseEvent> events = parse(List.of("id: event-1", "retry: 500", "data: hello", ""));

		assertThat(events).singleElement().asInstanceOf(type(SseResponseEvent.class)).satisfies(e -> {
			assertThat(e.sseEvent().id()).isEqualTo("event-1");
			assertThat(e.sseEvent().data()).isEqualTo("hello");
			assertThat(e.sseEvent().retry()).isEqualTo(500L);
		});
	}

	@Test
	void retryFieldIsParsedOnPrimingEventsWithEmptyData() {
		// Per 2025-11-25 spec (SEP-1699), servers may prime the client for
		// reconnection with an event carrying an id, a retry field and empty data.
		List<ResponseEvent> events = parse(List.of("id: event-1", "retry: 500", "data: ", ""));

		assertThat(events).singleElement().asInstanceOf(type(SseResponseEvent.class)).satisfies(e -> {
			assertThat(e.sseEvent().id()).isEqualTo("event-1");
			assertThat(e.sseEvent().data()).isEmpty();
			assertThat(e.sseEvent().retry()).isEqualTo(500L);
		});
	}

	@Test
	void nonNumericRetryValueIsIgnored() {
		// Per the SSE spec, a retry value that does not consist of ASCII digits only
		// must be ignored.
		List<ResponseEvent> events = parse(List.of("retry: not-a-number", "data: hello", ""));

		assertThat(events).singleElement()
			.asInstanceOf(type(SseResponseEvent.class))
			.satisfies(e -> assertThat(e.sseEvent().retry()).isNull());
	}

	@Test
	void retryValueStickiness() {
		// The reconnection time persists across events until overridden.
		List<ResponseEvent> events = parse(List.of("retry: 250", "data: first", "", "data: second", ""));

		assertThat(events).hasSize(2)
			.allSatisfy(e -> assertThat(((SseResponseEvent) e).sseEvent().retry()).isEqualTo(250L));
	}

	@Test
	void unknownFieldIsIgnored() {
		// Per the SSE spec, fields the client does not recognize must be ignored
		// rather than treated as an invalid response.
		List<ResponseEvent> events = parse(List.of("id: event-1", "someFutureField: whatever", "data: hello", ""));

		assertThat(events).singleElement().asInstanceOf(type(SseResponseEvent.class)).satisfies(e -> {
			assertThat(e.sseEvent().id()).isEqualTo("event-1");
			assertThat(e.sseEvent().data()).isEqualTo("hello");
		});
	}

	@Test
	void commentLineIsIgnored() {
		List<ResponseEvent> events = parse(List.of(": this is a comment", "data: hello", ""));

		assertThat(events).singleElement()
			.asInstanceOf(type(SseResponseEvent.class))
			.satisfies(e -> assertThat(e.sseEvent().data()).isEqualTo("hello"));
	}

}
