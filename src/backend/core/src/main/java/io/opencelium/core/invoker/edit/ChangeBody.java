package io.opencelium.core.invoker.edit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The body of a change: 1 JSON object. It is the JSON form of the invoker for a change of the full invoker, the JSON
 * form of 1 operation for a change of 1 operation, and the parts to change for a {@code PATCH} request. The merge of a
 * change of a part gives the JSON form of the full invoker as a change body too, as the input of the check. A body that
 * is not JSON, that is another JSON value than an object, that repeats a field, or that has text after the JSON value
 * is no change body. Each number is its exact decimal, so that a default value keeps each digit. The text of the record
 * shows no field, because a value of the body can be a credential.
 *
 * @param fields the fields of the JSON object, as a JSON parser gives them: maps, lists, texts, numbers, booleans and
 *               {@code null}
 */
record ChangeBody(Map<String, Object> fields) {

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	/** The record keeps a copy of the fields that nobody can change, with their order and their {@code null} values. */
	ChangeBody {
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/**
	 * @param body the bytes of the body of a request
	 * @return the change body; nothing when the bytes are no JSON object
	 */
	static Optional<ChangeBody> parse(byte[] body) {
		try {
			return Optional.ofNullable(JSON.readValue(body, OBJECT)).map(ChangeBody::new);
		}
		catch (JacksonException notJsonObject) {
			return Optional.empty();
		}
	}

	@Override
	public String toString() {
		return "ChangeBody[fields=" + fields.size() + "]";
	}

}
