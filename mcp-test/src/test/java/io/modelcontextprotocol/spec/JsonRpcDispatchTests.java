/*
 * Copyright 2026 - 2026 the original author or authors.
 */

package io.modelcontextprotocol.spec;

import static io.modelcontextprotocol.util.McpJsonMapperUtils.JSON_MAPPER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.Map;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies that {@link McpSchema#deserializeJsonRpcMessage} dispatches to the correct
 * concrete subtype for all four JSON-RPC message shapes, and that {@code params} /
 * {@code result} survive the round-trip.
 */
class JsonRpcDispatchTests {

	private final McpJsonMapper mapper = JSON_MAPPER;

	@Test
	void dispatchesRequest() throws IOException {
		String json = """
				{"jsonrpc":"2.0","id":"req-1","method":"tools/call","params":{"name":"echo","arguments":{"x":1}}}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCRequest.class);
		McpSchema.JSONRPCRequest req = (McpSchema.JSONRPCRequest) msg;
		assertThat(req.jsonrpc()).isEqualTo("2.0");
		assertThat(req.method()).isEqualTo("tools/call");
		assertThat(req.id()).isEqualTo("req-1");
		assertThat(req.params()).isNotNull();
	}

	@Test
	void dispatchesNotification() throws IOException {
		String json = """
				{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCNotification.class);
		McpSchema.JSONRPCNotification notif = (McpSchema.JSONRPCNotification) msg;
		assertThat(notif.method()).isEqualTo("notifications/initialized");
	}

	@Test
	void dispatchesSuccessResponse() throws IOException {
		String json = """
				{"jsonrpc":"2.0","id":"req-1","result":{"content":[{"type":"text","text":"hi"}]}}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCResponse.class);
		McpSchema.JSONRPCResponse resp = (McpSchema.JSONRPCResponse) msg;
		assertThat(resp.error()).isNull();
		assertThat(resp.result()).isNotNull();
	}

	@Test
	void dispatchesErrorResponse() throws IOException {
		String json = """
				{"jsonrpc":"2.0","id":"req-1","error":{"code":-32601,"message":"Method not found"}}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCResponse.class);
		McpSchema.JSONRPCResponse resp = (McpSchema.JSONRPCResponse) msg;
		assertThat(resp.error()).isNotNull();
		assertThat(resp.error().code()).isEqualTo(-32601);
		assertThat(resp.result()).isNull();
	}

	@Test
	void paramsMapSurvivesConvertValue() throws IOException {
		String json = """
				{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"echo","arguments":{"x":42}}}
				""";

		McpSchema.JSONRPCRequest req = (McpSchema.JSONRPCRequest) McpSchema.deserializeJsonRpcMessage(mapper, json);

		McpSchema.CallToolRequest call = mapper.convertValue(req.params(), new TypeRef<McpSchema.CallToolRequest>() {
		});
		assertThat(call.name()).isEqualTo("echo");
		@SuppressWarnings("unchecked")
		Map<String, Object> args = (Map<String, Object>) call.arguments();
		assertThat(((Number) args.get("x")).intValue()).isEqualTo(42);
	}

	// ---------------------------------------
	// Discrimination matrix edge cases
	// ---------------------------------------

	@Test
	void dispatchesRequestRegardlessOfKeyOrder() throws IOException {
		String json = """
				{"params":{"name":"echo"},"id":7,"method":"tools/call","jsonrpc":"2.0"}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCRequest.class);
		assertThat(((McpSchema.JSONRPCRequest) msg).id()).isEqualTo(7);
	}

	@Test
	void nestedDiscriminatorKeysDoNotAffectDispatch() throws IOException {
		String json = """
				{"jsonrpc":"2.0","id":1,"result":{"method":"nested","id":99,"error":{"code":1}}}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCResponse.class);
	}

	@Test
	void methodTakesPrecedenceOverResult() throws IOException {
		String json = """
				{"jsonrpc":"2.0","method":"tools/call","id":1,"result":{}}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCRequest.class);
	}

	@Test
	void unknownTopLevelKeysAreIgnored() throws IOException {
		String json = """
				{"jsonrpc":"2.0","method":"ping","id":"i-1","x-extension":{"a":[1,2,3]},"another":null}
				""";

		McpSchema.JSONRPCMessage msg = McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCRequest.class);
		assertThat(((McpSchema.JSONRPCRequest) msg).id()).isEqualTo("i-1");
	}

	@Test
	void integerIdIsPreserved() throws IOException {
		String json = """
				{"jsonrpc":"2.0","method":"ping","id":42}
				""";

		McpSchema.JSONRPCRequest req = (McpSchema.JSONRPCRequest) McpSchema.deserializeJsonRpcMessage(mapper, json);

		assertThat(req.id()).isEqualTo(42);
	}

	@Test
	void explicitNullIdIsRejectedAsRequest() {
		// an explicit null id means the "id" key is present, so the message is
		// dispatched as a request, which requires a non-null id
		String json = """
				{"jsonrpc":"2.0","method":"ping","id":null}
				""";

		assertThatThrownBy(() -> McpSchema.deserializeJsonRpcMessage(mapper, json))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void responseWithNullResultAndNoErrorIsRejected() {
		String json = """
				{"jsonrpc":"2.0","id":1,"result":null}
				""";

		assertThatThrownBy(() -> McpSchema.deserializeJsonRpcMessage(mapper, json))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void objectWithoutDiscriminatorKeysIsRejected() {
		String json = "{\"jsonrpc\":\"2.0\"}";

		assertThatThrownBy(() -> McpSchema.deserializeJsonRpcMessage(mapper, json))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageStartingWith("Cannot deserialize JSONRPCMessage:");
	}

	@Test
	void malformedJsonThrowsIOException() {
		String json = "{\"jsonrpc\":\"2.0\",\"method\":";

		assertThatThrownBy(() -> McpSchema.deserializeJsonRpcMessage(mapper, json)).isInstanceOf(IOException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "[1,2,3]", "\"a string\"", "42", "true", "null", "" })
	void nonObjectTopLevelThrowsIOException(String json) {
		assertThatThrownBy(() -> McpSchema.deserializeJsonRpcMessage(mapper, json)).isInstanceOf(IOException.class);
	}

}
