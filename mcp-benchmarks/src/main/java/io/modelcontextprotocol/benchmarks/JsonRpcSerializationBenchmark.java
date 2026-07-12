/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.benchmarks;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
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
 * Measures serialization throughput of a typical {@code tools/call} response — a
 * {@link io.modelcontextprotocol.spec.McpSchema.CallToolResult} with a single
 * {@code TextContent} wrapped in a {@link JSONRPCResponse} — which is the dominant
 * outbound message shape for MCP servers.
 *
 * <p>
 * Both {@code writeValueAsString} (used by the stdio and servlet transports) and
 * {@code writeValueAsBytes} are measured so that the cost of the intermediate
 * {@code String} materialization is visible. Run with {@code -prof gc} for allocation
 * rates.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class JsonRpcSerializationBenchmark {

	@Param({ "1024", "10240", "102400" })
	public int payloadSizeBytes;

	private McpJsonMapper jsonMapper;

	private JSONRPCResponse response;

	@Setup
	public void setUp() {
		this.jsonMapper = McpJsonDefaults.getMapper();
		this.response = JSONRPCResponse.result("42", BenchmarkPayloads.callToolResult(this.payloadSizeBytes));
	}

	@Benchmark
	public String writeValueAsString() throws IOException {
		return this.jsonMapper.writeValueAsString(this.response);
	}

	@Benchmark
	public byte[] writeValueAsBytes() throws IOException {
		return this.jsonMapper.writeValueAsBytes(this.response);
	}

}
