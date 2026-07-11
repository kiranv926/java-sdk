/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.client.transport;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.spec.HttpHeaders;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests that {@link HttpClientStreamableHttpTransport} honors the SSE {@code retry:}
 * field (server-instructed reconnection time) and resumes closed SSE streams with the
 * {@code Last-Event-ID} header.
 *
 * <p>
 * The server closes the SSE response to a request before delivering the response (after
 * sending a priming event carrying an event id and a {@code retry:} field, per SEP-1699).
 * The client is expected to reconnect with an HTTP GET carrying the {@code Last-Event-ID}
 * header, only after the server-instructed reconnection time has elapsed.
 */
@Timeout(30)
class HttpClientStreamableHttpTransportSseRetryTest {

	private static final long RETRY_MS = 300;

	private HttpServer server;

	private McpClientTransport transport;

	/** Records (timestampMillis, lastEventIdHeaderOrNull) for each GET request. */
	private final List<GetConnection> getConnections = new CopyOnWriteArrayList<>();

	private final List<McpSchema.JSONRPCMessage> handledMessages = new CopyOnWriteArrayList<>();

	/** Millisecond timestamp at which the server closed the POST SSE stream. */
	private volatile long postStreamCloseTime;

	/** Whether the POST SSE response should include a {@code retry:} field. */
	private volatile boolean sendRetryField = true;

	private record GetConnection(long timestamp, String lastEventId) {
	}

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(0), 0);
		server.createContext("/mcp", this::handleRequest);
		server.setExecutor(Executors.newCachedThreadPool());
		server.start();

		String host = "http://localhost:" + server.getAddress().getPort();
		transport = HttpClientStreamableHttpTransport.builder(host).build();
	}

	@AfterEach
	void stopServer() {
		StepVerifier.create(transport.closeGracefully()).verifyComplete();
		if (server != null) {
			server.stop(0);
		}
	}

	private void handleRequest(HttpExchange exchange) throws IOException {
		try {
			if ("POST".equals(exchange.getRequestMethod())) {
				String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set(HttpHeaders.MCP_SESSION_ID, "test-session");

				if (body.contains("\"warmup\"")) {
					// Plain JSON response, establishes the session
					String response = "{\"jsonrpc\":\"2.0\",\"result\":{},\"id\":\"warmup\"}";
					exchange.getResponseHeaders().set("Content-Type", "application/json");
					exchange.sendResponseHeaders(200, response.length());
					exchange.getResponseBody().write(response.getBytes(StandardCharsets.UTF_8));
				}
				else {
					// SSE response: send a priming event (id + optional retry + empty
					// data per SEP-1699), then close the stream without delivering
					// the response.
					exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
					exchange.sendResponseHeaders(200, 0);
					OutputStream os = exchange.getResponseBody();
					String retryLine = this.sendRetryField ? "retry: " + RETRY_MS + "\n" : "";
					os.write(("id: event-1\n" + retryLine + "data: \n\n").getBytes(StandardCharsets.UTF_8));
					os.flush();
					sleep(50);
					this.postStreamCloseTime = System.currentTimeMillis();
				}
			}
			else if ("GET".equals(exchange.getRequestMethod())) {
				String lastEventId = exchange.getRequestHeaders().getFirst(HttpHeaders.LAST_EVENT_ID);
				this.getConnections.add(new GetConnection(System.currentTimeMillis(), lastEventId));

				exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
				exchange.sendResponseHeaders(200, 0);
				OutputStream os = exchange.getResponseBody();
				if (lastEventId != null) {
					// Resumed stream: deliver the pending response
					String response = "{\"jsonrpc\":\"2.0\",\"id\":\"pending-request\",\"result\":{}}";
					os.write(("event: message\nid: event-2\ndata: " + response + "\n\n")
						.getBytes(StandardCharsets.UTF_8));
				}
				else {
					os.write(": keep-alive\n\n".getBytes(StandardCharsets.UTF_8));
				}
				os.flush();
			}
			else {
				exchange.sendResponseHeaders(200, 0);
			}
		}
		finally {
			exchange.close();
		}
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void connectAndEstablishSession() {
		StepVerifier.create(transport.connect(messageMono -> messageMono.doOnNext(this.handledMessages::add)))
			.verifyComplete();

		// Establish the session (also opens the general purpose GET stream)
		StepVerifier.create(transport.sendMessage(new McpSchema.JSONRPCRequest("warmup_method", "warmup", null)))
			.verifyComplete();
	}

	@Test
	void honorsServerInstructedRetryTimingAndSendsLastEventIdOnResume() {
		this.sendRetryField = true;
		connectAndEstablishSession();

		// Send a request that the server answers with an SSE stream closed before
		// the response is delivered
		transport.sendMessage(new McpSchema.JSONRPCRequest("test_method", "pending-request", null)).subscribe();

		// The client should resume the stream via GET with the Last-Event-ID header
		Awaitility.await()
			.atMost(Duration.ofSeconds(10))
			.until(() -> this.getConnections.stream().anyMatch(c -> c.lastEventId() != null));

		GetConnection resumed = this.getConnections.stream()
			.filter(c -> c.lastEventId() != null)
			.findFirst()
			.orElseThrow();

		assertThat(resumed.lastEventId()).isEqualTo("event-1");

		long delay = resumed.timestamp() - this.postStreamCloseTime;
		assertThat(delay).as("reconnect delay should honor the server-instructed retry value of %sms", RETRY_MS)
			.isGreaterThanOrEqualTo(RETRY_MS - 50)
			.isLessThan(5000);

		// The response delivered on the resumed stream reaches the message handler
		Awaitility.await()
			.atMost(Duration.ofSeconds(5))
			.until(() -> this.handledMessages.stream()
				.anyMatch(m -> m instanceof McpSchema.JSONRPCResponse response
						&& "pending-request".equals(response.id())));
	}

	@Test
	void resumesImmediatelyWhenNoRetrySpecified() {
		this.sendRetryField = false;
		connectAndEstablishSession();

		transport.sendMessage(new McpSchema.JSONRPCRequest("test_method", "pending-request", null)).subscribe();

		Awaitility.await()
			.atMost(Duration.ofSeconds(10))
			.until(() -> this.getConnections.stream().anyMatch(c -> c.lastEventId() != null));

		GetConnection resumed = this.getConnections.stream()
			.filter(c -> c.lastEventId() != null)
			.findFirst()
			.orElseThrow();

		assertThat(resumed.lastEventId()).isEqualTo("event-1");
	}

}
