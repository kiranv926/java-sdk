# MCP Observability Bundle (L3 — the portable proof)

Dashboards + alerting **as code** for the MCP observability standard. Every panel query
and every alert expression is keyed **only** to the L1 / quality metric names emitted by
`mcp-observation` (see [`McpObservationMetrics`](../src/main/java/io/modelcontextprotocol/observation/McpObservationMetrics.java)).
Because nothing here references any server's bespoke metrics, the **same** dashboard JSON
and the **same** alert rules run unmodified against any conforming MCP deployment — the
reference Java server, a Python server, or a TypeScript server — *iff each emits L1*.

> This bundle is the **adoption on-ramp and the portability proof**, not a field
> contribution by itself. The contribution is the agreed data model (L1) + its reference
> implementation (L2). The bundle only demonstrates that the data model travels.

## What's in here

| File | Role |
|---|---|
| `grafana/mcp-observability-dashboard.json` | Golden-signals + tool-quality board (tool-call rate, p99 latency, active operations, isError-behind-200 rate, invalid-selection rate, arg-/output-non-conformance). |
| `alerts/mcp-alerts.yml` | Prometheus alert rules: latency/error-rate, **isError-behind-200** rate, argument non-conformance, invalid selection, saturation. |
| `otel-collector-config.yaml` | OTLP-in → Prometheus-out + traces, with a **redaction** processor for the opt-in sensitive attributes. |
| `prometheus.yml` | Scrape + rule-file wiring. |
| `grafana/provisioning/` | Datasource + dashboard auto-provisioning. |
| `docker-compose.yml` | One-command demo: sample server → collector → Prometheus → Grafana. |

## Metric names (the portable contract)

Micrometer → Prometheus name mapping (dots→underscores; counters gain `_total`; the timer
becomes `_seconds` with `_bucket`/`_count`/`_sum`):

| Standard name | Prometheus series | Kind | Key labels |
|---|---|---|---|
| `mcp.server.operation.duration` | `mcp_server_operation_duration_seconds` | histogram | `mcp_method_name`, `network_transport`, `error_type` |
| `mcp.server.active_operations` | `mcp_server_active_operations` | gauge | `network_transport` |
| `mcp.server.tool.calls` | `mcp_server_tool_calls_total` | counter | `gen_ai_tool_name`, `is_error` |
| `mcp.tool.selection.valid` | `mcp_tool_selection_valid_total` | counter | `gen_ai_tool_name`, `result` |
| `mcp.tool.arguments.schema_conformant` | `mcp_tool_arguments_schema_conformant_total` | counter | `gen_ai_tool_name`, `result` |
| `mcp.tool.result.is_error` | `mcp_tool_result_is_error_total` | counter | `gen_ai_tool_name`, `result` |
| `mcp.tool.result.empty` | `mcp_tool_result_empty_total` | counter | `gen_ai_tool_name`, `result` |
| `mcp.tool.output.schema_conformant` | `mcp_tool_output_schema_conformant_total` | counter | `gen_ai_tool_name`, `result` |

**Cardinality discipline is part of the standard.** Tool *name* is a label (bounded by the
server's catalog); tool *arguments* are **never** labels — they are opt-in span attributes
routed through the collector's redaction processor.

## Wiring a server (L2)

Add the dependency and register one handler on the server builder — no change to any tool:

```java
MeterRegistry meterRegistry = /* your Micrometer registry, e.g. OTLP or Prometheus */;
ObservationRegistry observationRegistry = /* optional, for spans via a tracing bridge */;

McpServer.async(transportProvider)
    .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
    .observationHandler(new MicrometerMcpObservationHandler(meterRegistry, observationRegistry))
    .tools(/* ... */)
    .build();
```

With `micrometer-registry-otlp` (metrics) and `micrometer-tracing-bridge-otel` (spans) on
the classpath, the server exports OTLP to the collector; a Spring Boot app can instead
expose `/actuator/prometheus` and be scraped directly (see `prometheus.yml`).

## Run the demo

```bash
cd mcp-observation/bundle
docker compose up
```

Then open Grafana at <http://localhost:3000> (anonymous admin) — the **MCP Observability**
dashboard is provisioned and live. Prometheus is at <http://localhost:9090> with the alert
rules loaded. Build your own MCP server image under `./sample-server` (any server emitting
the L1 names works — that is the whole point).
