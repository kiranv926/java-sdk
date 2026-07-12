/*
 * Copyright 2026 - 2026 the original author or authors.
 */

package io.modelcontextprotocol.json.jackson2;

import java.io.IOException;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DatabindException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;

/**
 * Jackson-based implementation of JsonMapper. Wraps a Jackson ObjectMapper but keeps the
 * SDK decoupled from Jackson at the API level.
 */
public final class JacksonMcpJsonMapper implements McpJsonMapper {

	private final ObjectMapper objectMapper;

	/**
	 * Constructs a new JacksonMcpJsonMapper instance with the given ObjectMapper.
	 * @param objectMapper the ObjectMapper to be used for JSON serialization and
	 * deserialization. Must not be null.
	 * @throws IllegalArgumentException if the provided ObjectMapper is null.
	 */
	public JacksonMcpJsonMapper(ObjectMapper objectMapper) {
		if (objectMapper == null) {
			throw new IllegalArgumentException("ObjectMapper must not be null");
		}
		this.objectMapper = objectMapper;
	}

	/**
	 * Returns the underlying Jackson {@link ObjectMapper} used for JSON serialization and
	 * deserialization.
	 * @return the ObjectMapper instance
	 */
	public ObjectMapper getObjectMapper() {
		return objectMapper;
	}

	@Override
	public <T> T readValue(String content, Class<T> type) throws IOException {
		return objectMapper.readValue(content, type);
	}

	@Override
	public <T> T readValue(byte[] content, Class<T> type) throws IOException {
		return objectMapper.readValue(content, type);
	}

	@Override
	public <T> T readValue(String content, TypeRef<T> type) throws IOException {
		JavaType javaType = objectMapper.getTypeFactory().constructType(type.getType());
		return objectMapper.readValue(content, javaType);
	}

	@Override
	public <T> T readValue(byte[] content, TypeRef<T> type) throws IOException {
		JavaType javaType = objectMapper.getTypeFactory().constructType(type.getType());
		return objectMapper.readValue(content, javaType);
	}

	@Override
	public <T> T convertValue(Object fromValue, Class<T> type) {
		return objectMapper.convertValue(fromValue, type);
	}

	@Override
	public <T> T convertValue(Object fromValue, TypeRef<T> type) {
		JavaType javaType = objectMapper.getTypeFactory().constructType(type.getType());
		return objectMapper.convertValue(fromValue, javaType);
	}

	/**
	 * Single-parse override of the default two-pass implementation: a lightweight
	 * streaming scan of the top-level field names (nested values are skipped without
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

		try (JsonParser parser = objectMapper.createParser(content)) {
			if (parser.nextToken() != JsonToken.START_OBJECT) {
				throw new IOException("Cannot deserialize JSONRPCMessage: expected a JSON object but got: " + content);
			}
			while (parser.nextToken() == JsonToken.FIELD_NAME) {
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
			return objectMapper.readValue(content, messageType);
		}
		catch (DatabindException ex) {
			// The default implementation surfaces data-binding and validation failures
			// as IllegalArgumentException (via convertValue); preserve that contract.
			throw new IllegalArgumentException(ex.getMessage(), ex);
		}
	}

	@Override
	public String writeValueAsString(Object value) throws IOException {
		return objectMapper.writeValueAsString(value);
	}

	@Override
	public byte[] writeValueAsBytes(Object value) throws IOException {
		return objectMapper.writeValueAsBytes(value);
	}

}
