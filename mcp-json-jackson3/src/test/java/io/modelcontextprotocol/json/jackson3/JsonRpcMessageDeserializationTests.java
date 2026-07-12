/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.json.jackson3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;

import tools.jackson.databind.json.JsonMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;

/**
 * Tests for the single-parse {@link JacksonMcpJsonMapper#deserializeJsonRpcMessage}
 * override, verifying that it implements the exact discrimination rules and exception
 * contract of the default {@link McpJsonMapper#deserializeJsonRpcMessage} implementation.
 */
class JsonRpcMessageDeserializationTests {

	private final JacksonMcpJsonMapper mapper = new JacksonMcpJsonMapper(JsonMapper.builder().build());

	/**
	 * Exposes the default (two-pass) implementation by delegating only the abstract
	 * methods to the Jackson-backed mapper, so results of the single-parse override can
	 * be compared against it.
	 */
	private final McpJsonMapper defaultImplementation = new McpJsonMapper() {

		@Override
		public <T> T readValue(String content, Class<T> type) throws IOException {
			return mapper.readValue(content, type);
		}

		@Override
		public <T> T readValue(byte[] content, Class<T> type) throws IOException {
			return mapper.readValue(content, type);
		}

		@Override
		public <T> T readValue(String content, TypeRef<T> type) throws IOException {
			return mapper.readValue(content, type);
		}

		@Override
		public <T> T readValue(byte[] content, TypeRef<T> type) throws IOException {
			return mapper.readValue(content, type);
		}

		@Override
		public <T> T convertValue(Object fromValue, Class<T> type) {
			return mapper.convertValue(fromValue, type);
		}

		@Override
		public <T> T convertValue(Object fromValue, TypeRef<T> type) {
			return mapper.convertValue(fromValue, type);
		}

		@Override
		public String writeValueAsString(Object value) throws IOException {
			return mapper.writeValueAsString(value);
		}

		@Override
		public byte[] writeValueAsBytes(Object value) throws IOException {
			return mapper.writeValueAsBytes(value);
		}

	};

	@ParameterizedTest
	// @formatter:off
	@ValueSource(strings = {
			"{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"x\":[1,2,{\"y\":null}]}}}",
			"{\"params\":{\"name\":\"echo\"},\"id\":7,\"method\":\"tools/call\",\"jsonrpc\":\"2.0\"}",
			"{\"jsonrpc\":\"2.0\",\"id\":\"str-id\",\"method\":\"ping\"}",
			"{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
			"{\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{\"progress\":0.5}}",
			"{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"hi\"}]}}",
			"{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}",
			"{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"method\":\"nested\",\"id\":99,\"error\":{}}}",
			"{\"jsonrpc\":\"2.0\",\"method\":\"ping\",\"id\":\"i\",\"x-extension\":{\"a\":[1,2]},\"other\":null}" })
	// @formatter:on
	void overrideMatchesDefaultImplementation(String json) throws IOException {
		McpSchema.JSONRPCMessage singleParse = mapper.deserializeJsonRpcMessage(json);
		McpSchema.JSONRPCMessage twoPass = defaultImplementation.deserializeJsonRpcMessage(json);

		assertThat(singleParse).isEqualTo(twoPass);
		assertThat(singleParse.getClass()).isEqualTo(twoPass.getClass());
	}

	@Test
	void dispatchesRequest() throws IOException {
		McpSchema.JSONRPCMessage msg = mapper
			.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCRequest.class);
		assertThat(((McpSchema.JSONRPCRequest) msg).id()).isEqualTo(1);
	}

	@Test
	void dispatchesNotification() throws IOException {
		McpSchema.JSONRPCMessage msg = mapper
			.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCNotification.class);
	}

	@Test
	void dispatchesResponse() throws IOException {
		McpSchema.JSONRPCMessage msg = mapper.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}");

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCResponse.class);
	}

	@Test
	void methodTakesPrecedenceOverResult() throws IOException {
		McpSchema.JSONRPCMessage msg = mapper
			.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"method\":\"m\",\"id\":1,\"result\":{}}");

		assertThat(msg).isInstanceOf(McpSchema.JSONRPCRequest.class);
	}

	@Test
	void explicitNullIdIsRejectedAsRequest() {
		assertThatThrownBy(
				() -> mapper.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"method\":\"ping\",\"id\":null}"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void bindingFailureIsReportedAsIllegalArgumentException() {
		// dispatches as a response, but violates the result XOR error invariant
		assertThatThrownBy(() -> mapper.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":null}"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void objectWithoutDiscriminatorKeysIsRejected() {
		assertThatThrownBy(() -> mapper.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\"}"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageStartingWith("Cannot deserialize JSONRPCMessage:");
	}

	@Test
	void malformedJsonThrowsIOException() {
		assertThatThrownBy(() -> mapper.deserializeJsonRpcMessage("{\"jsonrpc\":\"2.0\",\"method\":"))
			.isInstanceOf(IOException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "[1,2,3]", "\"a string\"", "42", "true", "null", "" })
	void nonObjectTopLevelThrowsIOException(String json) {
		assertThatThrownBy(() -> mapper.deserializeJsonRpcMessage(json)).isInstanceOf(IOException.class);
	}

}
