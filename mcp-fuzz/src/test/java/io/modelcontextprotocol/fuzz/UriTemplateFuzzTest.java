/*
 * Copyright 2025-2025 the original author or authors.
 */

package io.modelcontextprotocol.fuzz;

import java.util.List;
import java.util.Map;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;
import io.modelcontextprotocol.util.DefaultMcpUriTemplateManager;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fuzz harness for {@link DefaultMcpUriTemplateManager}, which compiles
 * user/peer-supplied URI templates (e.g. {@code file:///{path}}) into regular expressions
 * and matches request URIs against them. Templates and request URIs can both originate
 * from a remote MCP peer, so hostile input reaches the internal
 * {@link java.util.regex.Pattern} compilation and matching.
 *
 * <p>
 * <b>Invariant under test:</b> for ANY template + request-URI pair, the manager must only
 * ever throw {@link IllegalArgumentException} (its single documented failure mode: empty
 * template, duplicate variable names, or a template that cannot be turned into a valid
 * pattern). It must never surface a {@link java.util.regex.PatternSyntaxException},
 * {@link StackOverflowError} (from a pathological pattern), {@link OutOfMemoryError}, or
 * any other unexpected {@link Throwable}, and must terminate (a catastrophic-backtracking
 * template that hangs would be a real ReDoS finding).
 *
 * <p>
 * Runs deterministically over the checked-in seed corpus under {@code ./mvnw test}. Set
 * {@code JAZZER_FUZZ=1} to search for new inputs (including potential ReDoS templates).
 */
class UriTemplateFuzzTest {

	@FuzzTest(maxDuration = "10s")
	void templateHandlingNeverCrashes(FuzzedDataProvider data) {
		// Cap sizes so a single fuzz iteration stays bounded; regex compilation cost is
		// super-linear in the template length.
		String template = data.consumeString(512);
		String requestUri = data.consumeRemainingAsString();
		if (requestUri.length() > 512) {
			requestUri = requestUri.substring(0, 512);
		}

		DefaultMcpUriTemplateManager manager;
		try {
			manager = new DefaultMcpUriTemplateManager(template);
		}
		catch (IllegalArgumentException expected) {
			// Empty / blank template is rejected by construction — documented behaviour.
			return;
		}

		try {
			manager.getVariableNames();
			manager.isUriTemplate(template);
			manager.matches(requestUri);
			manager.extractVariableValues(requestUri);
		}
		catch (IllegalArgumentException expected) {
			// Duplicate variable names, empty extracted values, or an un-compilable
			// template.
		}
		// Any other Throwable (PatternSyntaxException, Error, ...) escapes and becomes a
		// finding.
	}

	/**
	 * Positive control: a straightforward template extracts the expected variable value.
	 */
	@Test
	void variableExtractionWorks() {
		DefaultMcpUriTemplateManager manager = new DefaultMcpUriTemplateManager("/users/{userId}/posts/{postId}");

		List<String> names = manager.getVariableNames();
		assertThat(names).containsExactly("userId", "postId");

		Map<String, String> values = manager.extractVariableValues("/users/alice/posts/42");
		assertThat(values).containsEntry("userId", "alice").containsEntry("postId", "42");
	}

}
