/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.benchmarks.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * A {@link McpClientTransport} that speaks the stdio wire protocol (newline-delimited
 * JSON-RPC) over a pair of in-process piped streams instead of a child process.
 *
 * <p>
 * It mirrors the message handling of {@code StdioClientTransport} — the same
 * newline-escaping and framing on the outbound path and the same
 * {@link McpSchema#deserializeJsonRpcMessage} line-oriented parsing on the inbound path —
 * minus process management. Paired with the real {@code StdioServerTransportProvider},
 * this yields an honest in-JVM end-to-end client/server round trip that exercises the
 * full protocol stack (framing, deserialization, session dispatch, serialization) without
 * network or process-spawn noise.
 */
public final class PipedMcpClientTransport implements McpClientTransport {

	private final McpJsonMapper jsonMapper;

	private final InputStream inputStream;

	private final OutputStream outputStream;

	private final Sinks.Many<JSONRPCMessage> inboundSink = Sinks.many().unicast().onBackpressureBuffer();

	private volatile boolean isClosing = false;

	/**
	 * Creates a new transport.
	 * @param jsonMapper the JSON mapper for message (de)serialization
	 * @param inputStream the stream carrying messages from the server (the server's
	 * stdout)
	 * @param outputStream the stream carrying messages to the server (the server's stdin)
	 */
	public PipedMcpClientTransport(McpJsonMapper jsonMapper, InputStream inputStream, OutputStream outputStream) {
		this.jsonMapper = jsonMapper;
		this.inputStream = inputStream;
		this.outputStream = outputStream;
	}

	@Override
	public Mono<Void> connect(Function<Mono<JSONRPCMessage>, Mono<JSONRPCMessage>> handler) {
		return Mono.fromRunnable(() -> {
			this.inboundSink.asFlux().flatMap(message -> Mono.just(message).transform(handler)).subscribe();
			Thread inboundThread = new Thread(this::inboundReadLoop, "piped-client-inbound");
			inboundThread.setDaemon(true);
			inboundThread.start();
		});
	}

	private void inboundReadLoop() {
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(this.inputStream, StandardCharsets.UTF_8))) {
			String line;
			while (!this.isClosing && (line = reader.readLine()) != null) {
				JSONRPCMessage message = McpSchema.deserializeJsonRpcMessage(this.jsonMapper, line);
				if (!this.inboundSink.tryEmitNext(message).isSuccess()) {
					break;
				}
			}
		}
		catch (IOException e) {
			// stream closed
		}
		finally {
			this.isClosing = true;
			this.inboundSink.tryEmitComplete();
		}
	}

	@Override
	public Mono<Void> sendMessage(JSONRPCMessage message) {
		return Mono.fromRunnable(() -> {
			try {
				String jsonMessage = this.jsonMapper.writeValueAsString(message);
				// Escape any embedded newlines in the JSON message as per spec
				jsonMessage = jsonMessage.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n");

				synchronized (this.outputStream) {
					this.outputStream.write(jsonMessage.getBytes(StandardCharsets.UTF_8));
					this.outputStream.write("\n".getBytes(StandardCharsets.UTF_8));
					this.outputStream.flush();
				}
			}
			catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
	}

	@Override
	public Mono<Void> closeGracefully() {
		return Mono.fromRunnable(() -> {
			this.isClosing = true;
			try {
				this.outputStream.close();
				this.inputStream.close();
			}
			catch (IOException e) {
				// ignore on close
			}
		});
	}

	@Override
	public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
		return this.jsonMapper.convertValue(data, typeRef);
	}

}
