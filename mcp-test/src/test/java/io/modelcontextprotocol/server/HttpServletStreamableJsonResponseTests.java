/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.server;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.server.transport.TomcatTestUtil;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.LifecycleState;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for the opt-in {@code application/json} response mode of
 * {@link HttpServletStreamableServerTransportProvider} (issue #844). Raw HTTP is used so
 * that the {@code Content-Type} and body framing (JSON vs SSE) can be asserted precisely.
 *
 * @author Kiran Kumar Vuyyuru
 */
@Timeout(15)
class HttpServletStreamableJsonResponseTests {

	private static final int PORT = TomcatTestUtil.findAvailablePort();

	private static final String MESSAGE_ENDPOINT = "/mcp/message";

	private static final String BASE_URL = "http://localhost:" + PORT + MESSAGE_ENDPOINT;

	private static final String ACCEPT = "application/json, text/event-stream";

	private static final Tool ECHO_TOOL = Tool.builder("echo").description("Echoes the input").build();

	private HttpServletStreamableServerTransportProvider transportProvider;

	private Tomcat tomcat;

	private McpAsyncServer mcpServer;

	private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private void startServer(boolean jsonResponse, McpServerFeatures.AsyncToolSpecification tool) {
		this.transportProvider = HttpServletStreamableServerTransportProvider.builder()
			.mcpEndpoint(MESSAGE_ENDPOINT)
			.jsonResponse(jsonResponse)
			.build();

		this.tomcat = TomcatTestUtil.createTomcatServer("", PORT, this.transportProvider);
		try {
			this.tomcat.start();
			assertThat(this.tomcat.getServer().getState()).isEqualTo(LifecycleState.STARTED);
		}
		catch (Exception e) {
			throw new RuntimeException("Failed to start Tomcat", e);
		}

		this.mcpServer = McpServer.async(this.transportProvider)
			.serverInfo("test-server", "1.0.0")
			.capabilities(McpSchema.ServerCapabilities.builder().tools(true).logging().build())
			.tools(tool)
			.build();
	}

	@AfterEach
	public void after() {
		if (this.mcpServer != null) {
			this.mcpServer.close();
		}
		if (this.transportProvider != null) {
			this.transportProvider.closeGracefully().block();
		}
		if (this.tomcat != null) {
			try {
				this.tomcat.stop();
				this.tomcat.destroy();
			}
			catch (LifecycleException e) {
				throw new RuntimeException("Failed to stop Tomcat", e);
			}
		}
	}

	private static McpServerFeatures.AsyncToolSpecification echoTool() {
		return McpServerFeatures.AsyncToolSpecification.builder()
			.tool(ECHO_TOOL)
			.callHandler((exchange, request) -> Mono
				.just(CallToolResult.builder().addContent(new TextContent("echo-result")).build()))
			.build();
	}

	private static McpServerFeatures.AsyncToolSpecification notifyingTool() {
		return McpServerFeatures.AsyncToolSpecification.builder()
			.tool(Tool.builder("notify").description("Sends a logging notification then returns").build())
			.callHandler((exchange, request) -> exchange
				.loggingNotification(
						McpSchema.LoggingMessageNotification.builder(McpSchema.LoggingLevel.INFO, "mid-call")
							.logger("notify")
							.build())
				.then(Mono.just(CallToolResult.builder().addContent(new TextContent("done")).build())))
			.build();
	}

	/**
	 * Initializes a session and returns the assigned mcp-session-id.
	 */
	private String initializeSession() throws Exception {
		String initBody = """
				{"jsonrpc":"2.0","id":"init-1","method":"initialize","params":{"protocolVersion":"2025-06-18",\
				"capabilities":{},"clientInfo":{"name":"test-client","version":"1.0.0"}}}""";
		HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL))
			.header("Accept", ACCEPT)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(initBody))
			.build();
		HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		String sessionId = response.headers().firstValue("mcp-session-id").orElseThrow();

		// Complete the lifecycle handshake with the initialized notification.
		HttpRequest initialized = HttpRequest.newBuilder(URI.create(BASE_URL))
			.header("Accept", ACCEPT)
			.header("Content-Type", "application/json")
			.header("mcp-session-id", sessionId)
			.POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"))
			.build();
		this.httpClient.send(initialized, HttpResponse.BodyHandlers.ofString());
		return sessionId;
	}

	private HttpResponse<String> callTool(String sessionId, String toolName) throws Exception {
		String body = "{\"jsonrpc\":\"2.0\",\"id\":\"call-1\",\"method\":\"tools/call\",\"params\":{\"name\":\""
				+ toolName + "\",\"arguments\":{}}}";
		HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL))
			.header("Accept", ACCEPT)
			.header("Content-Type", "application/json")
			.header("mcp-session-id", sessionId)
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		return this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void jsonResponseModeReturnsApplicationJsonWithoutSseFraming() throws Exception {
		startServer(true, echoTool());
		String sessionId = initializeSession();

		HttpResponse<String> response = callTool(sessionId, "echo");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/json");
		// No SSE framing.
		assertThat(response.body()).doesNotContain("event:").doesNotContain("data:");
		// A single JSON-RPC result object.
		assertThat(response.body()).startsWith("{").contains("\"jsonrpc\":\"2.0\"").contains("\"id\":\"call-1\"");
		assertThat(response.body()).contains("\"result\"").contains("echo-result");
	}

	@Test
	void defaultModeReturnsTextEventStream() throws Exception {
		startServer(false, echoTool());
		String sessionId = initializeSession();

		HttpResponse<String> response = callTool(sessionId, "echo");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");
		// SSE framing carries the JSON-RPC response.
		assertThat(response.body()).contains("event: message").contains("data:").contains("echo-result");
	}

	@Test
	void jsonResponseModeReturnsJsonRpcErrorForUnknownMethod() throws Exception {
		startServer(true, echoTool());
		String sessionId = initializeSession();

		HttpResponse<String> response = callTool(sessionId, "does-not-exist");

		// HTTP 200 with a JSON-RPC tool-execution error result (isError=true), per MCP.
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/json");
		assertThat(response.body()).contains("\"id\":\"call-1\"");
	}

	@Test
	void jsonResponseModeFailsExplicitlyWhenHandlerEmitsServerInitiatedMessage() throws Exception {
		startServer(true, notifyingTool());
		String sessionId = initializeSession();

		HttpResponse<String> response = callTool(sessionId, "notify");

		// The handler attempted a server-initiated notification, which JSON response mode
		// cannot carry: it fails explicitly rather than silently dropping or misrouting.
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/json");
		assertThat(response.body()).contains("\"error\"").contains("JSON response mode");
	}

}
