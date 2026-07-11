/*
 * Copyright 2024-2024 the original author or authors.
 */

package io.modelcontextprotocol.client.transport;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.json.gson.GsonMcpJsonMapper;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Framing tests for {@link StdioClientTransport} using a loopback echo subprocess: every
 * message the client writes is echoed back byte-for-byte, so a successful round trip
 * proves the outbound bytes formed exactly one newline-terminated line with no embedded
 * raw line breaks (an embedded newline would split the JSON across two unparseable
 * lines).
 *
 * @author Christian Tzolov
 */
class StdioClientTransportFramingTests {

	private final McpJsonMapper jsonMapper = new GsonMcpJsonMapper();

	private StdioClientTransport transport;

	private List<JSONRPCMessage> received;

	@BeforeEach
	void setUp() {
		String javaExecutable = System.getProperty("java.home") + "/bin/java";
		ServerParameters params = ServerParameters.builder(javaExecutable)
			.args("-cp", System.getProperty("java.class.path"), StdioEchoTestServer.class.getName())
			.build();

		this.transport = new StdioClientTransport(params, this.jsonMapper);
		this.received = new CopyOnWriteArrayList<>();
		this.transport.connect(mono -> mono.doOnNext(this.received::add)).block(Duration.ofSeconds(10));
	}

	@AfterEach
	void tearDown() {
		if (this.transport != null) {
			this.transport.closeGracefully().block(Duration.ofSeconds(10));
		}
	}

	@Test
	void shouldRoundTripMessageWithEmbeddedLineBreaksInStrings() {
		String textWithLineBreaks = "line1\nline2\r\nline3\rline4";
		String largeBlob = "A".repeat(64 * 1024);
		McpSchema.JSONRPCRequest request = new McpSchema.JSONRPCRequest(McpSchema.JSONRPC_VERSION, "test/echo", 1,
				Map.of("text", textWithLineBreaks, "blob", largeBlob));

		this.transport.sendMessage(request).block(Duration.ofSeconds(5));

		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> this.received.size() == 1);

		assertThat(this.received.get(0)).isInstanceOf(McpSchema.JSONRPCRequest.class);
		McpSchema.JSONRPCRequest roundTripped = (McpSchema.JSONRPCRequest) this.received.get(0);
		assertThat(roundTripped.method()).isEqualTo("test/echo");
		assertThat(((Number) roundTripped.id()).longValue()).isEqualTo(1L);
		Map<String, Object> params = this.jsonMapper.convertValue(roundTripped.params(),
				new TypeRef<Map<String, Object>>() {
				});
		assertThat(params.get("text")).isEqualTo(textWithLineBreaks);
		assertThat(params.get("blob")).isEqualTo(largeBlob);
	}

	@Test
	void shouldDelimitConsecutiveMessages() {
		this.transport
			.sendMessage(new McpSchema.JSONRPCNotification(McpSchema.JSONRPC_VERSION, "notifications/first",
					Map.of("key", "value")))
			.block(Duration.ofSeconds(5));
		this.transport
			.sendMessage(new McpSchema.JSONRPCNotification(McpSchema.JSONRPC_VERSION, "notifications/second",
					Map.of("key", "value")))
			.block(Duration.ofSeconds(5));

		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> this.received.size() == 2);

		assertThat(((McpSchema.JSONRPCNotification) this.received.get(0)).method()).isEqualTo("notifications/first");
		assertThat(((McpSchema.JSONRPCNotification) this.received.get(1)).method()).isEqualTo("notifications/second");
	}

}
