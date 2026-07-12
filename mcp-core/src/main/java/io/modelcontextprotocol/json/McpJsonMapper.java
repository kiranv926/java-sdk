/*
 * Copyright 2025 - 2025 the original author or authors.
 */

package io.modelcontextprotocol.json;

import java.io.IOException;
import java.util.HashMap;

import io.modelcontextprotocol.spec.McpSchema;

/**
 * Abstraction for JSON serialization/deserialization to decouple the SDK from any
 * specific JSON library. A default implementation backed by Jackson is provided in
 * io.modelcontextprotocol.spec.json.jackson.JacksonJsonMapper.
 */
public interface McpJsonMapper {

	/**
	 * Deserialize JSON string into a target type.
	 * @param content JSON as String
	 * @param type target class
	 * @return deserialized instance
	 * @param <T> generic type
	 * @throws IOException on parse errors
	 */
	<T> T readValue(String content, Class<T> type) throws IOException;

	/**
	 * Deserialize JSON bytes into a target type.
	 * @param content JSON as bytes
	 * @param type target class
	 * @return deserialized instance
	 * @param <T> generic type
	 * @throws IOException on parse errors
	 */
	<T> T readValue(byte[] content, Class<T> type) throws IOException;

	/**
	 * Deserialize JSON string into a parameterized target type.
	 * @param content JSON as String
	 * @param type parameterized type reference
	 * @return deserialized instance
	 * @param <T> generic type
	 * @throws IOException on parse errors
	 */
	<T> T readValue(String content, TypeRef<T> type) throws IOException;

	/**
	 * Deserialize JSON bytes into a parameterized target type.
	 * @param content JSON as bytes
	 * @param type parameterized type reference
	 * @return deserialized instance
	 * @param <T> generic type
	 * @throws IOException on parse errors
	 */
	<T> T readValue(byte[] content, TypeRef<T> type) throws IOException;

	/**
	 * Convert a value to a given type, useful for mapping nested JSON structures.
	 * @param fromValue source value
	 * @param type target class
	 * @return converted value
	 * @param <T> generic type
	 */
	<T> T convertValue(Object fromValue, Class<T> type);

	/**
	 * Convert a value to a given parameterized type.
	 * @param fromValue source value
	 * @param type target type reference
	 * @return converted value
	 * @param <T> generic type
	 */
	<T> T convertValue(Object fromValue, TypeRef<T> type);

	/**
	 * Deserialize a JSON string into the matching {@link McpSchema.JSONRPCMessage
	 * JSON-RPC message} subtype.
	 *
	 * <p>
	 * The concrete subtype is determined by the presence of top-level keys in the JSON
	 * object, applying the following rules in order:
	 * <ol>
	 * <li>{@code method} and {@code id} present (even with a {@code null} value) &rarr;
	 * {@link McpSchema.JSONRPCRequest}</li>
	 * <li>{@code method} present without {@code id} &rarr;
	 * {@link McpSchema.JSONRPCNotification}</li>
	 * <li>{@code result} or {@code error} present &rarr;
	 * {@link McpSchema.JSONRPCResponse}</li>
	 * </ol>
	 * Keys nested inside {@code params}, {@code result}, etc. do not participate in the
	 * discrimination — only top-level keys of the root object are considered. Unknown
	 * top-level keys are ignored.
	 *
	 * <p>
	 * The default implementation performs two passes: the payload is first materialized
	 * into an intermediate {@code Map} for structural inspection and then converted to
	 * the target type via {@link #convertValue(Object, Class)}. Implementations are
	 * encouraged to override this method with a more efficient single-parse variant, but
	 * any override must preserve the discrimination rules and the exception contract
	 * described here.
	 * @param content JSON as String; must be a JSON object at the top level
	 * @return the deserialized message as {@link McpSchema.JSONRPCRequest},
	 * {@link McpSchema.JSONRPCNotification} or {@link McpSchema.JSONRPCResponse}
	 * @throws IOException if the content is not syntactically valid JSON or is not a JSON
	 * object at the top level
	 * @throws IllegalArgumentException if the JSON object matches none of the rules
	 * above, or if it structurally matches a subtype but fails validation while binding
	 * to it (e.g. a request with a {@code null} id)
	 */
	default McpSchema.JSONRPCMessage deserializeJsonRpcMessage(String content) throws IOException {
		var map = readValue(content, new TypeRef<HashMap<String, Object>>() {
		});
		if (map == null) {
			throw new IOException("Cannot deserialize JSONRPCMessage: expected a JSON object but got: " + content);
		}

		// Determine message type based on specific JSON structure
		if (map.containsKey("method") && map.containsKey("id")) {
			return convertValue(map, McpSchema.JSONRPCRequest.class);
		}
		else if (map.containsKey("method") && !map.containsKey("id")) {
			return convertValue(map, McpSchema.JSONRPCNotification.class);
		}
		else if (map.containsKey("result") || map.containsKey("error")) {
			return convertValue(map, McpSchema.JSONRPCResponse.class);
		}

		throw new IllegalArgumentException("Cannot deserialize JSONRPCMessage: " + content);
	}

	/**
	 * Serialize an object to JSON string.
	 * @param value object to serialize
	 * @return JSON as String
	 * @throws IOException on serialization errors
	 */
	String writeValueAsString(Object value) throws IOException;

	/**
	 * Serialize an object to JSON bytes.
	 * @param value object to serialize
	 * @return JSON as bytes
	 * @throws IOException on serialization errors
	 */
	byte[] writeValueAsBytes(Object value) throws IOException;

}
