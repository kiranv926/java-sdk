/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.benchmarks;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import io.modelcontextprotocol.benchmarks.support.PipedMcpClientTransport;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Measures the in-JVM end-to-end latency of a synchronous {@code tools/call}: sync client
 * -> stdio wire framing -> real {@code StdioServerTransportProvider} -> server session
 * dispatch -> tool handler -> response serialization -> client response correlation.
 *
 * <p>
 * The client and server are connected by in-process piped streams
 * ({@link PipedMcpClientTransport} speaking the stdio wire protocol), so the numbers
 * capture SDK protocol overhead — JSON serialization/deserialization on both sides,
 * newline framing, reactive session dispatch and thread hops — without network, HTTP or
 * process-spawn costs. The tool handler returns a pre-built constant result, so no
 * business logic is measured. The {@code responseSizeBytes} parameter varies the size of
 * the returned {@code CallToolResult}; the request is a small fixed {@code tools/call}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class ToolCallRoundTripBenchmark {

	private static final Map<String, Object> EMPTY_JSON_SCHEMA = Map.of("type", "object", "properties", Map.of());

	@Param({ "128", "10240" })
	public int responseSizeBytes;

	private McpSyncServer server;

	private McpSyncClient client;

	private CallToolRequest request;

	@Setup(Level.Trial)
	public void setUp() throws IOException {
		McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();

		// client -> server pipe (the server's stdin)
		PipedOutputStream clientOut = new PipedOutputStream();
		PipedInputStream serverIn = new PipedInputStream(clientOut, 1 << 20);
		// server -> client pipe (the server's stdout)
		PipedOutputStream serverOut = new PipedOutputStream();
		PipedInputStream clientIn = new PipedInputStream(serverOut, 1 << 20);

		CallToolResult echoResult = BenchmarkPayloads.callToolResult(this.responseSizeBytes);
		var echoTool = McpServerFeatures.SyncToolSpecification.builder()
			.tool(McpSchema.Tool.builder("echo", EMPTY_JSON_SCHEMA).description("Returns a fixed payload").build())
			.callHandler((exchange, callRequest) -> echoResult)
			.build();

		this.server = McpServer.sync(new StdioServerTransportProvider(jsonMapper, serverIn, serverOut))
			.serverInfo("benchmark-server", "1.0.0")
			.tools(echoTool)
			.build();

		this.client = McpClient.sync(new PipedMcpClientTransport(jsonMapper, clientIn, clientOut))
			.clientInfo(McpSchema.Implementation.builder("benchmark-client", "1.0.0").build())
			.requestTimeout(Duration.ofSeconds(10))
			.build();
		this.client.initialize();

		this.request = CallToolRequest.builder("echo").arguments(Map.of("text", "ping")).build();
	}

	@TearDown(Level.Trial)
	public void tearDown() {
		this.client.close();
		this.server.close();
	}

	@Benchmark
	public CallToolResult callTool() {
		return this.client.callTool(this.request);
	}

}
