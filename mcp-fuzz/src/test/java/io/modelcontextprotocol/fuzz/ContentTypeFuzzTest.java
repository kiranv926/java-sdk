/*
 * Copyright 2025-2025 the original author or authors.
 */

package io.modelcontextprotocol.fuzz;

import java.io.IOException;

import com.code_intelligence.jazzer.junit.FuzzTest;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.Content;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fuzz harness for polymorphic {@link Content} deserialization. {@code Content} is
 * dispatched to a concrete subtype ({@code TextContent}, {@code ImageContent},
 * {@code AudioContent}, {@code EmbeddedResource}, {@code ResourceLink}) via the JSON
 * {@code "type"} discriminator (Jackson {@code @JsonTypeInfo}). A malicious server
 * controls the discriminator and the payload, making polymorphic type resolution a
 * classic deserialization attack surface.
 *
 * <p>
 * <b>Invariant under test:</b> for ANY input, deserializing into {@link Content} may only
 * return a value or throw {@link IOException} / a Jackson {@link JacksonException} /
 * another {@link RuntimeException} (e.g. {@link IllegalArgumentException} from a record's
 * compact constructor). It must never surface a {@link StackOverflowError},
 * {@link OutOfMemoryError} or any other {@link Error}, and an unknown/attacker-chosen
 * {@code "type"} must not resolve to an unexpected class or otherwise crash the JVM.
 *
 * <p>
 * Runs deterministically over the checked-in seed corpus (valid variants +
 * unknown/missing discriminators) under {@code ./mvnw test}. Set {@code JAZZER_FUZZ=1} to
 * search.
 */
class ContentTypeFuzzTest {

	private static final McpJsonMapper MAPPER = new JacksonMcpJsonMapper(JsonMapper.builder().build());

	@FuzzTest(maxDuration = "10s")
	void contentDeserializationNeverCrashesTheJvm(String input) {
		if (input == null) {
			return;
		}
		try {
			Content content = MAPPER.readValue(input, Content.class);
			// If it resolved, it must be a non-null concrete Content whose type()
			// accessor works.
			if (content != null) {
				assertThat(content.type()).isNotNull();
			}
		}
		catch (IOException | RuntimeException expected) {
			// Unknown discriminator, malformed JSON, or record-validation failure — all
			// acceptable.
		}
		// Errors are deliberately uncaught: a StackOverflowError/OOM here would be a DoS
		// finding.
	}

	/**
	 * Positive control: a well-formed text content payload resolves to
	 * {@link TextContent}.
	 */
	@Test
	void textContentResolves() throws IOException {
		Content content = MAPPER.readValue("{\"type\":\"text\",\"text\":\"hello\"}", Content.class);

		assertThat(content).isInstanceOf(TextContent.class);
		assertThat(content.type()).isEqualTo("text");
	}

}
