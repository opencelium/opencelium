package io.opencelium.core.workflow.shared;

import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

final class StrictJson {

	/** Set here, so that a new version of the parser does not change them: 1 very long number can cost much time. */
	private static final StreamReadConstraints PARSER_LIMITS = StreamReadConstraints.builder()
		.maxNestingDepth(500)
		.maxNameLength(WorkflowBody.MAX_KEY_BYTES)
		.maxNumberLength(1_000)
		.build();

	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder().streamReadConstraints(PARSER_LIMITS).build())
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private StrictJson() {
	}

	static <T> Optional<T> read(byte[] body, TypeReference<T> type) {
		try {
			return Optional.ofNullable(JSON.readValue(body, type));
		}
		catch (JacksonException notOneValueOfTheType) {
			return Optional.empty();
		}
	}

}
