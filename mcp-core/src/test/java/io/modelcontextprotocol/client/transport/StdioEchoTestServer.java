/*
 * Copyright 2024-2024 the original author or authors.
 */

package io.modelcontextprotocol.client.transport;

import java.io.IOException;

/**
 * Minimal test server that echoes stdin to stdout byte-for-byte. Used by
 * {@link StdioClientTransportFramingTests} to verify the outbound message framing of the
 * stdio client transport through a loopback round trip.
 */
public class StdioEchoTestServer {

	public static void main(String[] args) throws IOException {
		int b;
		while ((b = System.in.read()) != -1) {
			System.out.write(b);
			if (b == '\n') {
				System.out.flush();
			}
		}
		System.out.flush();
	}

}
