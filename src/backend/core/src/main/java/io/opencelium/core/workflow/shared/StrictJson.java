package io.opencelium.core.workflow.shared;

import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The strict reader of each JSON body of the workflow endpoints. A key that occurs 2 times in 1 JSON object refuses the
 * full body, at each depth, because a reader that keeps only the last value loses a part without a message. A number
 * keeps each of its digits.
 * <p>
 * The limits of the JSON parser also refuse the full body, so that a small body cannot cost much time: more than 500
 * levels, a key of more than 50,000 bytes in UTF-8, and a number of more than 1,000 characters or with an exponent that
 * Java cannot hold.
 */
final class StrictJson {

	/** The limits of the JSON parser. They are set here, so that a new version of the parser does not change them. */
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

	/**
	 * @param body the bytes of the body of a request
	 * @param type the Java type of the JSON value, an object or an array
	 * @return the value; nothing when the bytes are not exactly 1 JSON value of the type, or when the reader refuses them
	 */
	static <T> Optional<T> read(byte[] body, TypeReference<T> type) {
		try {
			return Optional.ofNullable(JSON.readValue(body, type));
		}
		catch (JacksonException notOneValueOfTheType) {
			return Optional.empty();
		}
	}

}
