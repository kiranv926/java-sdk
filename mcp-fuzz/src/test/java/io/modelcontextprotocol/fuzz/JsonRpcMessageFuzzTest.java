/*
 * Copyright 2025-2025 the original author or authors.
 */

package io.modelcontextprotocol.fuzz;

import java.io.IOException;

import com.code_intelligence.jazzer.junit.FuzzTest;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fuzz harness for {@link McpSchema#deserializeJsonRpcMessage(McpJsonMapper, String)} —
 * the entry point that turns raw bytes coming off a transport into a typed JSON-RPC
 * message. A malicious MCP <em>server</em> fully controls this input when attacking a
 * client, so it is a prime hostile-response attack surface.
 *
 * <p>
 * <b>Invariant under test:</b> for ANY input string, {@code deserializeJsonRpcMessage}
 * may only terminate by either (a) returning a {@link JSONRPCMessage}, or (b) throwing
 * one of the SDK's documented / expected exception types — {@link IOException},
 * {@link IllegalArgumentException} (structural / MCP-id validation), or a Jackson
 * {@link JacksonException} (malformed JSON / stream-read-constraint violation, which is
 * unchecked in Jackson 3). It must NEVER escape with a {@link StackOverflowError},
 * {@link OutOfMemoryError} or any other {@link Error}: those would let a hostile server
 * crash the client JVM (DoS). A deeply-nested "depth bomb" seed guards the
 * StackOverflow/OOM case specifically — Jackson's {@code StreamReadConstraints} should
 * convert it into a bounded exception rather than a native stack overflow.
 *
 * <p>
 * Runs deterministically over the checked-in seed corpus under {@code ./mvnw test}
 * (jazzer-junit regression mode). Set {@code JAZZER_FUZZ=1} to mutate and search for new
 * inputs.
 */
class JsonRpcMessageFuzzTest {

	private static final McpJsonMapper MAPPER = new JacksonMcpJsonMapper(JsonMapper.builder().build());

	@FuzzTest(maxDuration = "10s")
	void deserializeNeverCrashesTheJvm(String input) {
		if (input == null) {
			return;
		}
		try {
			JSONRPCMessage message = McpSchema.deserializeJsonRpcMessage(MAPPER, input);
			// If it parsed, the contract says it is one of the three concrete message
			// types with a
			// non-null jsonrpc discriminator.
			assertThat(message).isNotNull();
			assertThat(message.jsonrpc()).isNotNull();
		}
		catch (IOException | RuntimeException expected) {
			// IllegalArgumentException (structural / MCP id rules), JacksonException (bad
			// JSON or a
			// stream-read-constraint breach), NumberFormatException, etc. are all
			// acceptable,
			// documented failure modes for hostile input.
		}
		// Any Error (StackOverflowError, OutOfMemoryError, ...) is intentionally NOT
		// caught: if one
		// escapes, Jazzer records it as a finding, which is exactly the DoS we are
		// hunting for.
	}

	/**
	 * Positive control: a well-formed request must round-trip through serialize →
	 * deserialize and come back as the same typed message. Guards against a fuzzing
	 * change silently breaking the happy path.
	 */
	@Test
	void validRequestRoundTrips() throws IOException {
		JSONRPCRequest original = new JSONRPCRequest("2.0", "tools/call", 42, null);
		String json = MAPPER.writeValueAsString(original);

		JSONRPCMessage parsed = McpSchema.deserializeJsonRpcMessage(MAPPER, json);

		assertThat(parsed).isInstanceOf(JSONRPCRequest.class);
		JSONRPCRequest parsedRequest = (JSONRPCRequest) parsed;
		assertThat(parsedRequest.method()).isEqualTo("tools/call");
		assertThat(parsedRequest.jsonrpc()).isEqualTo("2.0");
	}

}
