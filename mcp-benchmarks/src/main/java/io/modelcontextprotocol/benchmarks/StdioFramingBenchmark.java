/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.benchmarks;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Measures the outbound stdio framing path: serialize a JSON-RPC message, escape embedded
 * newlines, and write the UTF-8 bytes plus the newline delimiter to the output stream.
 *
 * <p>
 * <strong>Provenance:</strong> the benchmark body is a line-for-line extraction of the
 * per-message write step in
 * {@code StdioServerTransportProvider.StdioMcpSessionTransport#startOutboundProcessing()}
 * (mcp-core), which is identical in shape to
 * {@code StdioClientTransport#startOutboundProcessing()}. The real code lives inside a
 * private reactive pipeline that cannot be invoked per-operation in isolation, so the
 * write step is replicated here verbatim — including the per-message
 * {@code String.replace} escaping chain and the per-message
 * {@code "\n".getBytes(StandardCharsets.UTF_8)} allocation. If the transport write path
 * changes, this benchmark must be updated to match.
 *
 * <p>
 * The output stream is a discarding sink, so the numbers isolate serialization plus
 * framing without OS pipe effects. Run with {@code -prof gc} to see the copy/allocation
 * overhead of the escape chain and the {@code String -> byte[]} conversion.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class StdioFramingBenchmark {

	@Param({ "1024", "10240", "102400" })
	public int payloadSizeBytes;

	private McpJsonMapper jsonMapper;

	private JSONRPCMessage message;

	private OutputStream outputStream;

	@Setup
	public void setUp() {
		this.jsonMapper = McpJsonDefaults.getMapper();
		this.message = JSONRPCResponse.result("42", BenchmarkPayloads.callToolResult(this.payloadSizeBytes));
		this.outputStream = OutputStream.nullOutputStream();
	}

	@Benchmark
	public int serializeAndFrame() throws IOException {
		// Mirrors StdioServerTransportProvider.startOutboundProcessing() on main
		String jsonMessage = this.jsonMapper.writeValueAsString(this.message);
		// Escape any embedded newlines in the JSON message as per spec
		jsonMessage = jsonMessage.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n");

		byte[] bytes = jsonMessage.getBytes(StandardCharsets.UTF_8);
		synchronized (this.outputStream) {
			this.outputStream.write(bytes);
			this.outputStream.write("\n".getBytes(StandardCharsets.UTF_8));
			this.outputStream.flush();
		}
		return bytes.length;
	}

}
