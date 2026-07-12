/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.benchmarks;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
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
 * Measures {@link McpSchema#deserializeJsonRpcMessage} throughput — the entry point every
 * transport (stdio, SSE, Streamable HTTP) funnels inbound messages through.
 *
 * <p>
 * The current implementation parses the JSON text into a {@code HashMap} first and then
 * runs {@code convertValue} against the target record type, i.e. every inbound message is
 * materialized twice. Run with {@code -prof gc} to observe the allocation cost of that
 * double materialization ({@code gc.alloc.rate.norm} grows roughly linearly with payload
 * size and is approximately twice what a single-pass parse would allocate).
 *
 * <p>
 * Parameters cover the three JSON-RPC shapes ({@code tools/call} request, logging
 * notification, {@code CallToolResult} response) at approximately 1KB, 10KB and 100KB.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class JsonRpcDeserializationBenchmark {

	@Param({ "REQUEST", "NOTIFICATION", "RESPONSE" })
	public String messageType;

	@Param({ "1024", "10240", "102400" })
	public int payloadSizeBytes;

	private McpJsonMapper jsonMapper;

	private String json;

	@Setup
	public void setUp() {
		this.jsonMapper = McpJsonDefaults.getMapper();
		this.json = BenchmarkPayloads.json(this.messageType, this.payloadSizeBytes, this.jsonMapper);
	}

	@Benchmark
	public McpSchema.JSONRPCMessage deserialize() throws IOException {
		return McpSchema.deserializeJsonRpcMessage(this.jsonMapper, this.json);
	}

}
