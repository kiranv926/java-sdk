# MCP JMH Benchmarks

[JMH](https://github.com/openjdk/jmh) micro-benchmarks for the hot paths of the Java MCP SDK.

This module is an internal tool, like `conformance-tests`: it is part of the reactor build
(so it always compiles and stays in sync with the SDK), but it is **never published to Maven
Central** (`maven.deploy.skip=true` and excluded from the release profile). It contains no
tests, so `./mvnw test` compiles it and runs nothing — benchmarks only execute when you launch
them explicitly.

## Benchmarks

| Benchmark | What it measures |
|---|---|
| `JsonRpcDeserializationBenchmark` | `McpSchema.deserializeJsonRpcMessage` — the inbound entry point for every transport. Parameterized over message shape (request / notification / response) and ~1KB / 10KB / 100KB payloads. Run with `-prof gc` to see the allocation cost of the current Map-then-`convertValue` double materialization. |
| `JsonRpcSerializationBenchmark` | `writeValueAsString` / `writeValueAsBytes` of a typical `tools/call` response (`CallToolResult` in a `JSONRPCResponse`). |
| `StdioFramingBenchmark` | The outbound stdio write path: serialize + newline-escape + frame + write. Line-for-line extraction of the write step in `StdioServerTransportProvider#startOutboundProcessing()` (the real code sits inside a private reactive pipeline and cannot be invoked per-operation); must be kept in sync if the transport changes. |
| `ToolCallRoundTripBenchmark` | In-JVM end-to-end sync `tools/call` through the real `McpSyncClient` / `McpSyncServer` / `StdioServerTransportProvider` stack over piped streams. The tool returns a pre-built constant result, so the number is pure SDK protocol overhead (serialization both ways, framing, session dispatch, thread hops). |

All benchmarks use the default JSON binding of the flagship `mcp` artifact (Jackson 3 via
`McpJsonDefaults.getMapper()`). To compare bindings, swap the `mcp` dependency for
`mcp-core` + `mcp-json-jackson2` and rebuild.

## Running

Build the self-contained benchmarks jar and run it (the canonical JMH workflow):

```bash
./mvnw -pl mcp-benchmarks -am package -DskipTests
java -jar mcp-benchmarks/target/benchmarks.jar
```

Useful variations:

```bash
# List available benchmarks
java -jar mcp-benchmarks/target/benchmarks.jar -l

# Quick smoke run (short warmup/iterations — indicative only)
java -jar mcp-benchmarks/target/benchmarks.jar -wi 2 -i 3 -w 1 -r 1 -f 1

# One benchmark, with GC/allocation profiling
java -jar mcp-benchmarks/target/benchmarks.jar JsonRpcDeserializationBenchmark -prof gc

# Machine-readable output for comparisons
java -jar mcp-benchmarks/target/benchmarks.jar -rf json -rff results.json
```

## Interpreting results (please read before quoting numbers)

- **Numbers are machine-relative.** Absolute scores depend on CPU, JDK, OS scheduler and
  thermal state. Only compare runs from the same machine, same JDK, same power profile.
  When posting results, include `java -version` and the hardware.
- **Prefer relative deltas.** The intended use is A/B comparison of a change on one machine
  (run on `main`, run on your branch, compare), not cross-machine or cross-language claims.
- For trustworthy numbers use the JMH annotation defaults or longer runs (e.g. `-f 2`),
  close noisy applications, and on laptops pin to AC power. Short `-wi/-i` runs are for
  smoke-testing only.
- `ToolCallRoundTripBenchmark` includes inter-thread handoffs; expect higher variance than
  the single-threaded serialization benchmarks.

## Results template

Copy this table when reporting a comparison:

| Benchmark | Params | Baseline (main) | Candidate | Delta |
|---|---|---|---|---|
| `deserialize` | REQUEST, 10240 | | | |
| `writeValueAsString` | 10240 | | | |
| `serializeAndFrame` | 10240 | | | |
| `callTool` | 10240 | | | |

Environment: `<CPU>` / `<RAM>` / `<OS>` / `<java -version>` / JMH args `<...>`

## Illustrative sample numbers

Captured with a **short smoke run** (`-wi 2 -i 3 -w 1 -r 1 -f 1`) on an Apple laptop
(macOS, OpenJDK 17.0.17, Homebrew build) — indicative only, not a reference measurement:

```text
Benchmark                                         (messageType)  (payloadSizeBytes)  (responseSizeBytes)   Mode  Cnt     Score     Error   Units
JsonRpcDeserializationBenchmark.deserialize             REQUEST                1024                  N/A  thrpt    3   893.449 ± 103.721  ops/ms
JsonRpcDeserializationBenchmark.deserialize             REQUEST               10240                  N/A  thrpt    3   228.861 ±  20.149  ops/ms
JsonRpcDeserializationBenchmark.deserialize             REQUEST              102400                  N/A  thrpt    3     4.600 ±   0.544  ops/ms
JsonRpcDeserializationBenchmark.deserialize        NOTIFICATION                1024                  N/A  thrpt    3   960.575 ±  35.946  ops/ms
JsonRpcDeserializationBenchmark.deserialize        NOTIFICATION               10240                  N/A  thrpt    3   232.480 ±  88.412  ops/ms
JsonRpcDeserializationBenchmark.deserialize        NOTIFICATION              102400                  N/A  thrpt    3     4.631 ±   0.416  ops/ms
JsonRpcDeserializationBenchmark.deserialize            RESPONSE                1024                  N/A  thrpt    3   854.932 ± 143.201  ops/ms
JsonRpcDeserializationBenchmark.deserialize            RESPONSE               10240                  N/A  thrpt    3   230.753 ±  25.081  ops/ms
JsonRpcDeserializationBenchmark.deserialize            RESPONSE              102400                  N/A  thrpt    3     4.551 ±   0.311  ops/ms
JsonRpcSerializationBenchmark.writeValueAsBytes             N/A                1024                  N/A  thrpt    3  1409.570 ± 209.360  ops/ms
JsonRpcSerializationBenchmark.writeValueAsBytes             N/A               10240                  N/A  thrpt    3   192.110 ±  13.714  ops/ms
JsonRpcSerializationBenchmark.writeValueAsBytes             N/A              102400                  N/A  thrpt    3    20.292 ±   1.444  ops/ms
JsonRpcSerializationBenchmark.writeValueAsString            N/A                1024                  N/A  thrpt    3  1732.437 ± 225.792  ops/ms
JsonRpcSerializationBenchmark.writeValueAsString            N/A               10240                  N/A  thrpt    3   241.745 ±  54.542  ops/ms
JsonRpcSerializationBenchmark.writeValueAsString            N/A              102400                  N/A  thrpt    3    15.756 ±   1.099  ops/ms
StdioFramingBenchmark.serializeAndFrame                     N/A                1024                  N/A  thrpt    3   986.613 ±  98.689  ops/ms
StdioFramingBenchmark.serializeAndFrame                     N/A               10240                  N/A  thrpt    3   125.123 ±  36.882  ops/ms
StdioFramingBenchmark.serializeAndFrame                     N/A              102400                  N/A  thrpt    3     9.806 ±   0.350  ops/ms
ToolCallRoundTripBenchmark.callTool                         N/A                 N/A                  128   avgt    3    34.940 ±   8.377   us/op
ToolCallRoundTripBenchmark.callTool                         N/A                 N/A                10240   avgt    3    54.443 ±   7.017   us/op
```

One observation already visible even in this smoke run: at 100KB payloads,
deserialization (~4.6 ops/ms) is 3-4x slower than serialization of the same shape
(~15-20 ops/ms) — consistent with the double materialization in
`deserializeJsonRpcMessage` (parse to `Map`, then `convertValue`).
