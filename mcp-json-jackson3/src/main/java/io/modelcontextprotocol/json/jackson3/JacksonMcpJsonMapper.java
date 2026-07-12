/*
 * Copyright 2026 - 2026 the original author or authors.
 */

package io.modelcontextprotocol.json.jackson3;

import java.io.IOException;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Jackson-based implementation of JsonMapper. Wraps a Jackson JsonMapper but keeps the
 * SDK decoupled from Jackson at the API level.
 */
public final class JacksonMcpJsonMapper implements McpJsonMapper {

	private final JsonMapper jsonMapper;

	/**
	 * Constructs a new JacksonMcpJsonMapper instance with the given JsonMapper.
	 * @param jsonMapper the JsonMapper to be used for JSON serialization and
	 * deserialization. Must not be null.
	 * @throws IllegalArgumentException if the provided JsonMapper is null.
	 */
	public JacksonMcpJsonMapper(JsonMapper jsonMapper) {
		if (jsonMapper == null) {
			throw new IllegalArgumentException("JsonMapper must not be null");
		}
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Returns the underlying Jackson {@link JsonMapper} used for JSON serialization and
	 * deserialization.
	 * @return the JsonMapper instance
	 */
	public JsonMapper getJsonMapper() {
		return jsonMapper;
	}

	@Override
	public <T> T readValue(String content, Class<T> type) throws IOException {
		try {
			return jsonMapper.readValue(content, type);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to read value", ex);
		}
	}

	@Override
	public <T> T readValue(byte[] content, Class<T> type) throws IOException {
		try {
			return jsonMapper.readValue(content, type);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to read value", ex);
		}
	}

	@Override
	public <T> T readValue(String content, TypeRef<T> type) throws IOException {
		JavaType javaType = jsonMapper.getTypeFactory().constructType(type.getType());
		try {
			return jsonMapper.readValue(content, javaType);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to read value", ex);
		}
	}

	@Override
	public <T> T readValue(byte[] content, TypeRef<T> type) throws IOException {
		JavaType javaType = jsonMapper.getTypeFactory().constructType(type.getType());
		try {
			return jsonMapper.readValue(content, javaType);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to read value", ex);
		}
	}

	@Override
	public <T> T convertValue(Object fromValue, Class<T> type) {
		return jsonMapper.convertValue(fromValue, type);
	}

	@Override
	public <T> T convertValue(Object fromValue, TypeRef<T> type) {
		JavaType javaType = jsonMapper.getTypeFactory().constructType(type.getType());
		return jsonMapper.convertValue(fromValue, javaType);
	}

	/**
	 * Single-parse override of the default two-pass implementation: a lightweight
	 * streaming scan of the top-level property names (nested values are skipped without
	 * being materialized) determines the concrete message type, and the payload is then
	 * bound directly to it in a single targeted read — avoiding the intermediate
	 * {@code Map} materialization and the {@code convertValue} re-walk of the default
	 * implementation, while preserving its discrimination rules and exception contract.
	 */
	@Override
	public McpSchema.JSONRPCMessage deserializeJsonRpcMessage(String content) throws IOException {
		boolean hasMethod = false;
		boolean hasId = false;
		boolean hasResult = false;
		boolean hasError = false;

		try (JsonParser parser = jsonMapper.createParser(content)) {
			if (parser.nextToken() != JsonToken.START_OBJECT) {
				throw new IOException("Cannot deserialize JSONRPCMessage: expected a JSON object but got: " + content);
			}
			while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
				switch (parser.currentName()) {
					case "method" -> hasMethod = true;
					case "id" -> hasId = true;
					case "result" -> hasResult = true;
					case "error" -> hasError = true;
					default -> {
					}
				}
				// Move to the value and skip it, including any nested structure
				parser.nextToken();
				parser.skipChildren();
			}
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to read value", ex);
		}

		Class<? extends McpSchema.JSONRPCMessage> messageType;
		if (hasMethod && hasId) {
			messageType = McpSchema.JSONRPCRequest.class;
		}
		else if (hasMethod) {
			messageType = McpSchema.JSONRPCNotification.class;
		}
		else if (hasResult || hasError) {
			messageType = McpSchema.JSONRPCResponse.class;
		}
		else {
			throw new IllegalArgumentException("Cannot deserialize JSONRPCMessage: " + content);
		}

		try {
			return jsonMapper.readValue(content, messageType);
		}
		catch (DatabindException ex) {
			// The default implementation surfaces data-binding and validation failures
			// as IllegalArgumentException (via convertValue); preserve that contract.
			throw new IllegalArgumentException(ex.getMessage(), ex);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to read value", ex);
		}
	}

	@Override
	public String writeValueAsString(Object value) throws IOException {
		try {
			return jsonMapper.writeValueAsString(value);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to write value as string", ex);
		}
	}

	@Override
	public byte[] writeValueAsBytes(Object value) throws IOException {
		try {
			return jsonMapper.writeValueAsBytes(value);
		}
		catch (JacksonException ex) {
			throw new IOException("Failed to write value as bytes", ex);
		}
	}

}
