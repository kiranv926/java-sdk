/*
 * Copyright 2024-2024 the original author or authors.
 */

package io.modelcontextprotocol.server.transport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerSession;
import io.modelcontextprotocol.spec.McpServerTransport;
import io.modelcontextprotocol.spec.json.gson.GsonMcpJsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.awaitility.Awaitility;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for the outbound message framing of {@link StdioServerTransportProvider}: each
 * serialized message must be written as a single line terminated by exactly one newline,
 * with no embedded raw line breaks.
 *
 * @author Christian Tzolov
 */
class StdioServerTransportFramingTests {

	private final McpJsonMapper jsonMapper = new GsonMcpJsonMapper();

	private CountDownLatch inputLatch;

	private InputStream blockedInputStream;

	private ByteArrayOutputStream outputStream;

	private StdioServerTransportProvider transportProvider;

	@BeforeEach
	void setUp() {
		this.inputLatch = new CountDownLatch(1);
		// Keep the inbound side open (blocked) so that the transport does not initiate
		// its shutdown sequence while the outbound framing is being verified.
		this.blockedInputStream = new InputStream() {
			@Override
			public int read() throws IOException {
				try {
					inputLatch.await();
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return -1;
			}
		};
		this.outputStream = new ByteArrayOutputStream();
	}

	@AfterEach
	void tearDown() {
		this.inputLatch.countDown();
		if (this.transportProvider != null) {
			this.transportProvider.closeGracefully().block(Duration.ofSeconds(5));
		}
	}

	private McpServerTransport createSessionTransport(McpJsonMapper mapper) {
		this.transportProvider = new StdioServerTransportProvider(mapper, this.blockedInputStream, this.outputStream);

		AtomicReference<McpServerTransport> transportRef = new AtomicReference<>();
		McpServerSession mockSession = mock(McpServerSession.class);
		when(mockSession.closeGracefully()).thenReturn(Mono.empty());

		this.transportProvider.setSessionFactory(transport -> {
			transportRef.set(transport);
			return mockSession;
		});
		return transportRef.get();
	}

	private byte[] awaitWrittenBytes(int expectedNewlines) {
		Awaitility.await()
			.atMost(Duration.ofSeconds(5))
			.until(() -> countOccurrences(this.outputStream.toByteArray(), (byte) '\n') >= expectedNewlines);
		return this.outputStream.toByteArray();
	}

	private static long countOccurrences(byte[] bytes, byte target) {
		long count = 0;
		for (byte b : bytes) {
			if (b == target) {
				count++;
			}
		}
		return count;
	}

	@Test
	void shouldFrameMessageAsSingleNewlineTerminatedLine() throws Exception {
		McpServerTransport transport = createSessionTransport(this.jsonMapper);

		String textWithLineBreaks = "line1\nline2\r\nline3\rline4";
		String largeBlob = "A".repeat(64 * 1024);
		McpSchema.JSONRPCRequest request = new McpSchema.JSONRPCRequest(McpSchema.JSONRPC_VERSION, "test/method", 1,
				Map.of("text", textWithLineBreaks, "blob", largeBlob));

		transport.sendMessage(request).block(Duration.ofSeconds(5));

		byte[] written = awaitWrittenBytes(1);

		// Exactly one newline, and it is the trailing message delimiter
		assertThat(countOccurrences(written, (byte) '\n')).isEqualTo(1);
		assertThat(written[written.length - 1]).isEqualTo((byte) '\n');
		// No raw carriage returns anywhere
		assertThat(countOccurrences(written, (byte) '\r')).isZero();

		// The line round-trips to an identical message
		String line = new String(written, 0, written.length - 1, StandardCharsets.UTF_8);
		McpSchema.JSONRPCMessage deserialized = McpSchema.deserializeJsonRpcMessage(this.jsonMapper, line);
		assertThat(deserialized).isInstanceOf(McpSchema.JSONRPCRequest.class);
		McpSchema.JSONRPCRequest roundTripped = (McpSchema.JSONRPCRequest) deserialized;
		assertThat(roundTripped.method()).isEqualTo("test/method");
		assertThat(((Number) roundTripped.id()).longValue()).isEqualTo(1L);
		Map<String, Object> params = this.jsonMapper.convertValue(roundTripped.params(),
				new TypeRef<Map<String, Object>>() {
				});
		assertThat(params.get("text")).isEqualTo(textWithLineBreaks);
		assertThat(params.get("blob")).isEqualTo(largeBlob);
	}

	@Test
	void shouldDelimitConsecutiveMessagesWithSingleNewlines() throws Exception {
		McpServerTransport transport = createSessionTransport(this.jsonMapper);

		transport
			.sendMessage(new McpSchema.JSONRPCNotification(McpSchema.JSONRPC_VERSION, "notifications/first",
					Map.of("key", "value")))
			.block(Duration.ofSeconds(5));
		transport
			.sendMessage(new McpSchema.JSONRPCNotification(McpSchema.JSONRPC_VERSION, "notifications/second",
					Map.of("key", "value")))
			.block(Duration.ofSeconds(5));

		byte[] written = awaitWrittenBytes(2);

		assertThat(countOccurrences(written, (byte) '\n')).isEqualTo(2);
		assertThat(written[written.length - 1]).isEqualTo((byte) '\n');

		String[] lines = new String(written, StandardCharsets.UTF_8).split("\n");
		assertThat(lines).hasSize(2);
		assertThat(((McpSchema.JSONRPCNotification) McpSchema.deserializeJsonRpcMessage(this.jsonMapper, lines[0]))
			.method()).isEqualTo("notifications/first");
		assertThat(((McpSchema.JSONRPCNotification) McpSchema.deserializeJsonRpcMessage(this.jsonMapper, lines[1]))
			.method()).isEqualTo("notifications/second");
	}

	@Test
	void shouldEscapeRawLineBreaksEmittedByNonCompliantMapper() {
		// A mapper that emits raw line breaks (e.g. a pretty-printing serializer)
		McpServerTransport transport = createSessionTransport(new LineBreakInjectingMapper(this.jsonMapper));

		transport
			.sendMessage(new McpSchema.JSONRPCNotification(McpSchema.JSONRPC_VERSION, "notifications/pretty",
					Map.of("key", "value")))
			.block(Duration.ofSeconds(5));

		byte[] written = awaitWrittenBytes(1);

		// The injected raw line breaks must be escaped, leaving only the trailing
		// message delimiter
		assertThat(countOccurrences(written, (byte) '\n')).isEqualTo(1);
		assertThat(written[written.length - 1]).isEqualTo((byte) '\n');
		assertThat(countOccurrences(written, (byte) '\r')).isZero();
		assertThat(new String(written, StandardCharsets.UTF_8)).contains("\\n");
	}

	/**
	 * Delegating mapper that injects a raw line break after the opening brace, emulating
	 * a serializer configured with pretty printing.
	 */
	private static final class LineBreakInjectingMapper implements McpJsonMapper {

		private final McpJsonMapper delegate;

		LineBreakInjectingMapper(McpJsonMapper delegate) {
			this.delegate = delegate;
		}

		@Override
		public <T> T readValue(String content, Class<T> type) throws IOException {
			return this.delegate.readValue(content, type);
		}

		@Override
		public <T> T readValue(byte[] content, Class<T> type) throws IOException {
			return this.delegate.readValue(content, type);
		}

		@Override
		public <T> T readValue(String content, TypeRef<T> type) throws IOException {
			return this.delegate.readValue(content, type);
		}

		@Override
		public <T> T readValue(byte[] content, TypeRef<T> type) throws IOException {
			return this.delegate.readValue(content, type);
		}

		@Override
		public <T> T convertValue(Object fromValue, Class<T> type) {
			return this.delegate.convertValue(fromValue, type);
		}

		@Override
		public <T> T convertValue(Object fromValue, TypeRef<T> type) {
			return this.delegate.convertValue(fromValue, type);
		}

		@Override
		public String writeValueAsString(Object value) throws IOException {
			// Raw line breaks between tokens are valid JSON whitespace
			return this.delegate.writeValueAsString(value).replaceFirst("\\{", "{\r\n");
		}

		@Override
		public byte[] writeValueAsBytes(Object value) throws IOException {
			return writeValueAsString(value).getBytes(StandardCharsets.UTF_8);
		}

	}

}
