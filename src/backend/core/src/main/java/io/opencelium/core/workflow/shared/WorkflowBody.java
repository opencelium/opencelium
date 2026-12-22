package io.opencelium.core.workflow.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON body of a workflow, each field as the JSON form gives it: a {@link String} for a JSON text, a
 * {@link Number} with each digit of a JSON number, a {@link Boolean}, {@code null}, a {@link Map} in the order of the
 * body for a JSON object and a {@link java.util.List} for a JSON array. Nothing in it is examined yet: the body can
 * break each rule of a workflow. Its text shows no field, because a value can be a credential.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
public record WorkflowBody(Map<String, Object> fields) {

	/** The largest body of a workflow in bytes: 5 MB. */
	public static final int MAX_BYTES = 5 * 1024 * 1024;

	/** The limits of the JSON parser. They are set here, so that a new version of the parser does not change them. */
	private static final StreamReadConstraints PARSER_LIMITS = StreamReadConstraints.builder()
		.maxNestingDepth(500)
		.maxNameLength(50_000)
		.maxNumberLength(1_000)
		.build();

	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder().streamReadConstraints(PARSER_LIMITS).build())
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	/** The record keeps a copy of the fields that nobody can change, with their order and their {@code null} values. */
	public WorkflowBody {
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/**
	 * Reads a body strictly: a key that occurs 2 times in 1 JSON object refuses the full body, at each depth, because
	 * a reader that keeps only the last value loses a node without a message. The limits of the JSON parser also refuse
	 * the full body, so that a small body cannot cost much time: more than 500 levels, a key of more than 50,000
	 * characters, and a number of more than 1,000 characters or with an exponent that Java cannot hold.
	 *
	 * @param body the bytes of the body of a request
	 * @return the body; nothing when the bytes are not exactly 1 JSON object, or when an object in it repeats a key
	 */
	public static Optional<WorkflowBody> parse(byte[] body) {
		try {
			return Optional.ofNullable(JSON.readValue(body, OBJECT)).map(WorkflowBody::new);
		}
		catch (JacksonException notOneJsonObject) {
			return Optional.empty();
		}
	}

	/** Only the number of fields: no name and no value. */
	@Override
	public String toString() {
		return "WorkflowBody[fields=" + fields.size() + "]";
	}

}
