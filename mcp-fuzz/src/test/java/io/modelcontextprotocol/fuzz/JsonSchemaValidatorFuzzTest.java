/*
 * Copyright 2025-2025 the original author or authors.
 */

package io.modelcontextprotocol.fuzz;

import java.util.List;
import java.util.Map;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator.ValidationResponse;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fuzz harness for {@link DefaultJsonSchemaValidator} (Jackson 3 / networknt backed) —
 * the component that validates tool structured-output against a JSON schema. Both the
 * schema and the instance can be attacker-influenced (a malicious server supplies tool
 * schemas; a malicious client supplies structured content), so hostile input flows into
 * schema compilation and validation, including the networknt draft-2020-12 meta-schema
 * path.
 *
 * <p>
 * <b>Invariant under test:</b> for ANY (schema, instance) pair the validator must be
 * total — it returns a non-null {@link ValidationResponse} (valid or invalid) and never
 * throws, except the two documented {@link IllegalArgumentException}s for null schema /
 * null content. It must never surface a
 * {@link StackOverflowError}/{@link OutOfMemoryError} (e.g. from a self-referential
 * {@code $ref} or a deeply nested schema) or leak any other {@link Throwable} from the
 * underlying library.
 *
 * <p>
 * Sizes are capped so each iteration stays bounded (guard time). Runs deterministically
 * over the checked-in corpus under {@code ./mvnw test}; set {@code JAZZER_FUZZ=1} to
 * search.
 */
class JsonSchemaValidatorFuzzTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final JsonSchemaValidator VALIDATOR = new DefaultJsonSchemaValidator(JSON);

	private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
	};

	@FuzzTest(maxDuration = "10s")
	void validationIsTotalAndNeverCrashes(FuzzedDataProvider data) {
		// Cap sizes: schema compilation and meta-schema validation cost grows quickly
		// with size.
		String schemaJson = data.consumeString(1024);
		String instanceJson = data.consumeRemainingAsString();
		if (instanceJson.length() > 1024) {
			instanceJson = instanceJson.substring(0, 1024);
		}

		Map<String, Object> schema;
		try {
			schema = JSON.readValue(schemaJson, MAP_TYPE);
		}
		catch (RuntimeException notAnObject) {
			// Fuzzed bytes were not a JSON object; nothing to validate against.
			return;
		}
		if (schema == null) {
			return;
		}

		try {
			// validateSchema: run the schema itself through the draft-2020-12
			// meta-schema.
			ValidationResponse metaResult = VALIDATOR.validateSchema(schema);
			assertThat(metaResult).isNotNull();

			// validate: check a (string) instance against the fuzzed schema.
			ValidationResponse result = VALIDATOR.validate(schema, instanceJson);
			assertThat(result).isNotNull();
		}
		catch (IllegalArgumentException expected) {
			// Documented null-argument guard only; unreachable here since both args are
			// non-null,
			// but tolerated for completeness.
		}
		// Any other Throwable escaping (Error or a leaked library RuntimeException) is a
		// finding.
	}

	/**
	 * Positive control: a valid instance passes and an invalid one fails against a simple
	 * schema.
	 */
	@Test
	void validatesAgainstSimpleSchema() {
		Map<String, Object> schema = Map.of("type", "object", "properties", Map.of("name", Map.of("type", "string")),
				"required", List.of("name"));

		ValidationResponse ok = VALIDATOR.validate(schema, "{\"name\":\"alice\"}");
		assertThat(ok.valid()).isTrue();

		ValidationResponse bad = VALIDATOR.validate(schema, "{\"name\":123}");
		assertThat(bad.valid()).isFalse();
	}

}
