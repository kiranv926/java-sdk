/*
 * Copyright 2024-2026 the original author or authors.
 */

package io.modelcontextprotocol.observation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.MockMcpServerTransport;
import io.modelcontextprotocol.MockMcpServerTransportProvider;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.ProtocolVersions;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end tests wiring {@link MicrometerMcpObservationHandler} onto a real
 * {@link io.modelcontextprotocol.server.McpAsyncServer} via
 * {@code .observationHandler(...)} and driving inbound {@code tools/call} requests
 * through the actual dispatch seam. Proves the golden signals and the deterministic
 * quality signals fire at the protocol boundary - including the marquee case where the
 * transport call succeeds while the tool returns {@code isError:true}.
 *
 * @author Kiran Kumar Vuyyuru
 */
class ToolCallObservationIntegrationTests {

	private static final McpSchema.Implementation SERVER_INFO = McpSchema.Implementation.builder("obs-server", "1.0.0")
		.build();

	private static final McpSchema.Implementation CLIENT_INFO = McpSchema.Implementation.builder("obs-client", "1.0.0")
		.build();

	private static final McpSchema.JsonSchema STRICT_SCHEMA = McpSchema.JsonSchema.builder()
		.type("object")
		.properties(Map.of("age", Map.of("type", "integer", "minimum", 0)))
		.required(List.of("age"))
		.build();

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

	private McpServerFeatures.AsyncToolSpecification okTool() {
		Tool tool = Tool.builder("echo").description("echoes").build();
		return McpServerFeatures.AsyncToolSpecification.builder()
			.tool(tool)
			.callHandler((exchange,
					request) -> Mono.just(CallToolResult.builder()
						.content(List.of(TextContent.builder("ok").build()))
						.isError(false)
						.build()))
			.build();
	}

	private McpServerFeatures.AsyncToolSpecification boomTool() {
		Tool tool = Tool.builder("boom").description("fails at the application level").build();
		return McpServerFeatures.AsyncToolSpecification.builder()
			.tool(tool)
			.callHandler((exchange,
					request) -> Mono.just(CallToolResult.builder()
						.content(List.of(TextContent.builder("kaboom").build()))
						.isError(true)
						.build()))
			.build();
	}

	private McpServerFeatures.AsyncToolSpecification strictTool() {
		Tool tool = Tool.builder("strict").description("requires an integer age").inputSchema(STRICT_SCHEMA).build();
		return McpServerFeatures.AsyncToolSpecification.builder()
			.tool(tool)
			.callHandler((exchange, request) -> Mono
				.just(CallToolResult.builder().content(List.of(TextContent.builder("ok").build())).build()))
			.build();
	}

	private MockMcpServerTransportProvider startServer(boolean withObservation) {
		MockMcpServerTransport transport = new MockMcpServerTransport();
		MockMcpServerTransportProvider provider = new MockMcpServerTransportProvider(transport);
		McpServer.AsyncSpecification<?> spec = McpServer.async(provider)
			.serverInfo(SERVER_INFO)
			.capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
			.validateToolInputs(true)
			.tools(okTool(), boomTool(), strictTool());
		if (withObservation) {
			spec = spec.observationHandler(new MicrometerMcpObservationHandler(registry));
		}
		spec.build();
		provider.simulateIncomingMessage(initRequest());
		provider.simulateIncomingMessage(initializedNotification());
		transport.clearSentMessages();
		return provider;
	}

	private static McpSchema.JSONRPCRequest initRequest() {
		return new McpSchema.JSONRPCRequest(McpSchema.METHOD_INITIALIZE, UUID.randomUUID().toString(),
				McpSchema.InitializeRequest
					.builder(ProtocolVersions.MCP_2025_11_25, McpSchema.ClientCapabilities.builder().build(),
							CLIENT_INFO)
					.build());
	}

	private static McpSchema.JSONRPCNotification initializedNotification() {
		return new McpSchema.JSONRPCNotification(McpSchema.METHOD_NOTIFICATION_INITIALIZED);
	}

	private static McpSchema.JSONRPCRequest toolCall(CallToolRequest request) {
		return new McpSchema.JSONRPCRequest(McpSchema.METHOD_TOOLS_CALL, UUID.randomUUID().toString(), request);
	}

	private double counter(String name, String... tags) {
		Counter c = registry.find(name).tags(tags).counter();
		return (c != null) ? c.count() : 0.0;
	}

	@Test
	void successfulToolCallEmitsGoldenSignals() {
		MockMcpServerTransportProvider provider = startServer(true);

		provider.simulateIncomingMessage(toolCall(CallToolRequest.builder("echo").build()));

		// operation.duration for tools/call recorded with error.type=none (transport ok)
		assertThat(registry.get(McpObservationMetrics.SERVER_OPERATION_DURATION)
			.tag(McpObservationMetrics.TAG_METHOD_NAME, "tools/call")
			.tag(McpObservationMetrics.TAG_ERROR_TYPE, "none")
			.timer()
			.count()).isEqualTo(1L);
		// tool.calls counter, is_error=false
		assertThat(counter(McpObservationMetrics.SERVER_TOOL_CALLS, McpObservationMetrics.TAG_TOOL_NAME, "echo",
				McpObservationMetrics.TAG_IS_ERROR, "false"))
			.isEqualTo(1.0);
		// selection valid
		assertThat(counter(McpObservationMetrics.TOOL_SELECTION_VALID, McpObservationMetrics.TAG_TOOL_NAME, "echo",
				McpObservationMetrics.TAG_RESULT, "valid"))
			.isEqualTo(1.0);
	}

	@Test
	void isErrorBehindSuccessfulTransportCallIsSurfaced() {
		MockMcpServerTransportProvider provider = startServer(true);

		provider.simulateIncomingMessage(toolCall(CallToolRequest.builder("boom").build()));

		// The transport call SUCCEEDED (JSON-RPC response, not an error) ...
		assertThat(provider.getTransport().getLastSentMessage()).isInstanceOf(JSONRPCResponse.class);
		JSONRPCResponse response = (JSONRPCResponse) provider.getTransport().getLastSentMessage();
		assertThat(response.error()).isNull();
		// ... so operation.duration is recorded with error.type=none ...
		assertThat(registry.get(McpObservationMetrics.SERVER_OPERATION_DURATION)
			.tag(McpObservationMetrics.TAG_ERROR_TYPE, "none")
			.timer()
			.count()).isEqualTo(1L);
		// ... yet the application-level isError is caught by the quality signal
		// (marquee).
		assertThat(counter(McpObservationMetrics.TOOL_RESULT_IS_ERROR, McpObservationMetrics.TAG_TOOL_NAME, "boom",
				McpObservationMetrics.TAG_RESULT, "error"))
			.isEqualTo(1.0);
		assertThat(counter(McpObservationMetrics.SERVER_TOOL_CALLS, McpObservationMetrics.TAG_TOOL_NAME, "boom",
				McpObservationMetrics.TAG_IS_ERROR, "true"))
			.isEqualTo(1.0);
	}

	@Test
	void unknownToolEmitsInvalidSelection() {
		MockMcpServerTransportProvider provider = startServer(true);

		provider.simulateIncomingMessage(toolCall(CallToolRequest.builder("ghost").build()));

		assertThat(counter(McpObservationMetrics.TOOL_SELECTION_VALID, McpObservationMetrics.TAG_TOOL_NAME, "ghost",
				McpObservationMetrics.TAG_RESULT, "invalid"))
			.isEqualTo(1.0);
	}

	@Test
	void nonConformantArgumentsAreFlagged() {
		MockMcpServerTransportProvider provider = startServer(true);

		// age must be an integer >= 0; pass a string -> input validation fails
		provider.simulateIncomingMessage(
				toolCall(CallToolRequest.builder("strict").arguments(Map.of("age", "not-a-number")).build()));

		assertThat(counter(McpObservationMetrics.TOOL_ARGUMENTS_SCHEMA_CONFORMANT, McpObservationMetrics.TAG_TOOL_NAME,
				"strict", McpObservationMetrics.TAG_RESULT, "nonconformant"))
			.isEqualTo(1.0);
	}

	@Test
	void withoutObservationHandlerBehaviourIsUnchangedAndNothingIsEmitted() {
		MockMcpServerTransportProvider provider = startServer(false);

		provider.simulateIncomingMessage(toolCall(CallToolRequest.builder("echo").build()));

		// The tool still works: a normal JSON-RPC response is returned ...
		assertThat(provider.getTransport().getLastSentMessage()).isInstanceOf(JSONRPCResponse.class);
		// ... and no metrics were registered on the default (NOOP) path.
		assertThat(registry.getMeters()).isEmpty();
	}

}
