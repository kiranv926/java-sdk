/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.benchmarks;

import java.io.IOException;
import java.util.Map;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Builds representative JSON-RPC payloads for the benchmarks.
 *
 * <p>
 * Messages are padded with ASCII filler so that the serialized JSON is approximately the
 * requested size. The shapes mirror the most common wire traffic: {@code tools/call}
 * requests, {@code notifications/message} logging notifications, and
 * {@code CallToolResult} responses.
 */
final class BenchmarkPayloads {

	private BenchmarkPayloads() {
	}

	static JSONRPCMessage message(String messageType, int approximateSizeBytes, McpJsonMapper jsonMapper) {
		int baseline = serializedSize(build(messageType, ""), jsonMapper);
		int paddingSize = Math.max(1, approximateSizeBytes - baseline);
		return build(messageType, "a".repeat(paddingSize));
	}

	static String json(String messageType, int approximateSizeBytes, McpJsonMapper jsonMapper) {
		try {
			return jsonMapper.writeValueAsString(message(messageType, approximateSizeBytes, jsonMapper));
		}
		catch (IOException e) {
			throw new IllegalStateException("Failed to serialize benchmark payload", e);
		}
	}

	static CallToolResult callToolResult(int approximateSizeBytes) {
		return CallToolResult.builder()
			.addContent(TextContent.builder("a".repeat(approximateSizeBytes)).build())
			.isError(false)
			.build();
	}

	private static JSONRPCMessage build(String messageType, String padding) {
		return switch (messageType) {
			case "REQUEST" -> new JSONRPCRequest(McpSchema.METHOD_TOOLS_CALL, "42",
					CallToolRequest.builder("echo").arguments(Map.of("text", padding)).build());
			case "NOTIFICATION" -> new JSONRPCNotification(McpSchema.METHOD_NOTIFICATION_MESSAGE,
					Map.of("level", "info", "logger", "benchmark", "data", padding));
			case "RESPONSE" -> JSONRPCResponse.result("42",
					CallToolResult.builder().addContent(TextContent.builder(padding).build()).isError(false).build());
			default -> throw new IllegalArgumentException("Unknown message type: " + messageType);
		};
	}

	private static int serializedSize(JSONRPCMessage message, McpJsonMapper jsonMapper) {
		try {
			return jsonMapper.writeValueAsBytes(message).length;
		}
		catch (IOException e) {
			throw new IllegalStateException("Failed to size benchmark payload", e);
		}
	}

}
