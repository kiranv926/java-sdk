# mcp-fuzz — Jazzer fuzz harnesses

Continuous fuzz-testing for the MCP Java SDK's untrusted-input parsing and deserialization
surface. The threat model is a **malicious MCP server attacking a client** (and, for the schema
validator, a malicious peer in either direction): every harness feeds attacker-controlled bytes
into a real SDK parser and asserts a robustness invariant.

## Harnesses

| Harness | System under test | Invariant (see the class header for the full statement) |
|---|---|---|
| `JsonRpcMessageFuzzTest` | `McpSchema.deserializeJsonRpcMessage` | Only documented exceptions escape; never a `StackOverflowError`/`OutOfMemoryError`. Seeded with a 2000-deep **depth bomb**. Valid messages round-trip. |
| `SseLineParserFuzzTest` | `ResponseSubscribers.SseLineSubscriber` (SSE line parser) | Terminates; surfaces at most a single `McpTransportException`, never any other `Throwable`/hang. Seeded with the **#1047 / #685 `retry:` reproducer**. |
| `UriTemplateFuzzTest` | `DefaultMcpUriTemplateManager` | Only `IllegalArgumentException`; no `PatternSyntaxException`, ReDoS hang, or `Error`. |
| `JsonSchemaValidatorFuzzTest` | `DefaultJsonSchemaValidator` (Jackson 3) | Total function: always returns a `ValidationResponse`, never crashes (self-`$ref`/deep-nesting guarded). Sizes capped. |
| `ContentTypeFuzzTest` | Polymorphic `Content` deserialization (`@JsonTypeInfo` `type` discriminator) | Attacker-chosen discriminator never crashes the JVM or resolves to an unexpected type. |

Each harness ships a small **seed corpus** under
`src/test/resources/<package>/<ClassName>Inputs/<methodName>/`.

## Running

**Regression mode (default, what CI / `./mvnw test` runs).** No native fuzzer, pure JVM: every
seed file plus the empty input is replayed deterministically as an ordinary JUnit test. Fast
(the whole module runs in a few seconds).

```bash
./mvnw -pl mcp-fuzz -am test
```

**Fuzzing mode (local / OSS-Fuzz).** Mutates inputs with libFuzzer to search for new crashes:

```bash
JAZZER_FUZZ=1 ./mvnw -pl mcp-fuzz test -Dtest='JsonRpcMessageFuzzTest#deserializeNeverCrashesTheJvm'
```

Verified working on macOS arm64 (Apple Silicon): ~1.3M exec in 11 s for the JSON-RPC harness,
~180 k exec/s for the SSE harness, no findings.

## Why this is a separate JUnit-5 module (design note)

`jazzer-junit` (latest `0.30.0`) depends on **JUnit Jupiter / Platform 5.x** and is **not
compatible with JUnit 6**, which the rest of this reactor uses (`junit.version=6.0.2` in the
parent POM). Adding jazzer directly to `mcp-core` / `mcp-json-jackson3` would put two
incompatible `junit-platform` versions on one classpath and destabilize the existing JUnit 6
suites.

This module therefore **quarantines** the fuzzing dependency: it pins JUnit 5 locally (via
`junit-bom`, overriding jazzer's transitive `5.9.0`) and touches nothing in the JUnit 6 modules.
It is never published (`maven.deploy.skip=true`, excluded from the `release` profile), mirroring
the existing `conformance-tests` module. When jazzer-junit ships JUnit 6 support, the harnesses
can migrate into the respective modules' `src/test/java` and this module can be dropped.

## OSS-Fuzz

The SDK is not yet enrolled in `google/oss-fuzz`. These `@FuzzTest` harnesses are OSS-Fuzz-ready:
a `build.sh` using the Jazzer JUnit build convention can target this module directly, giving
continuous fuzzing with the seed corpora as a starting point.

## Security findings

**None to date.** The two short local fuzz sessions run so far (JSON-RPC deserialize and the SSE
line parser, ~11 s each) produced **no crashes**; in particular the JSON depth bomb is safely
contained by Jackson 3's `StreamReadConstraints` (a bounded exception, not a native stack
overflow).

If a fuzz run **does** find a crash (a `crash-*` reproducer file, or a failing regression):

1. **Do not** open a public GitHub issue or PR, and **do not** commit the crashing input as a
   seed. Treat it as a potential vulnerability first.
2. Report it privately per [`SECURITY.md`](../SECURITY.md) — via the repository's GitHub Security
   Advisory process — including the harness name, the reproducer bytes (e.g. base64 of the
   `crash-*` file), the stack trace, and the assessed impact (e.g. remote DoS of an MCP client by
   a malicious server).
3. Only after a fix ships should the reproducer be added to the seed corpus as a permanent
   regression guard.
