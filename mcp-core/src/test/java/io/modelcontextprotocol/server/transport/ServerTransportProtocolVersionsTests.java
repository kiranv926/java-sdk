/*
 * Copyright 2026-2026 the original author or authors.
 */

package io.modelcontextprotocol.server.transport;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.ProtocolVersions;
import io.modelcontextprotocol.spec.json.gson.GsonMcpJsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests that the servlet-based server transports only advertise the protocol versions
 * whose transport behavior they actually implement.
 *
 * @see <a href="https://github.com/modelcontextprotocol/java-sdk/issues/750">#750</a>
 */
class ServerTransportProtocolVersionsTests {

	private static final McpJsonMapper JSON_MAPPER = new GsonMcpJsonMapper();

	@Test
	void streamableProviderDoesNotAdvertisePreStreamableVersions() {
		var transportProvider = HttpServletStreamableServerTransportProvider.builder().jsonMapper(JSON_MAPPER).build();

		// The Streamable HTTP transport was introduced in 2025-03-26; the 2024-11-05
		// revision only defines the stdio and HTTP with SSE transports.
		assertThat(transportProvider.protocolVersions()).containsExactly(ProtocolVersions.MCP_2025_03_26,
				ProtocolVersions.MCP_2025_06_18, ProtocolVersions.MCP_2025_11_25);
	}

	@Test
	void statelessTransportDoesNotAdvertisePreStreamableVersions() {
		var transport = HttpServletStatelessServerTransport.builder().jsonMapper(JSON_MAPPER).build();

		assertThat(transport.protocolVersions()).containsExactly(ProtocolVersions.MCP_2025_03_26,
				ProtocolVersions.MCP_2025_06_18, ProtocolVersions.MCP_2025_11_25);
	}

	@Test
	void sseProviderAdvertisesOnlyLegacyHttpSseVersion() {
		var transportProvider = HttpServletSseServerTransportProvider.builder()
			.jsonMapper(JSON_MAPPER)
			.messageEndpoint("/mcp/message")
			.build();

		assertThat(transportProvider.protocolVersions()).containsExactly(ProtocolVersions.MCP_2024_11_05);
	}

}
