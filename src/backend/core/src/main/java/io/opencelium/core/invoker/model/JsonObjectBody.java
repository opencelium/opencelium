package io.opencelium.core.invoker.model;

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
 * The body of a request that is 1 JSON object: the JSON form of an invoker for a make and for a change of the full
 * invoker, the JSON form of 1 operation for a change of 1 operation, and the parts to change for a {@code PATCH}
 * request. The merge of a change of a part gives the JSON form of the full invoker in this form too, as the input of
 * the check. A body that is not JSON, that is another JSON value than an object, that repeats a field, or that has text
 * after the JSON value is no such body. Each number is its exact decimal, so that a default value keeps each digit. The
 * text of the record shows no field, because a value of the body can be a credential.
 *
 * @param fields the fields of the JSON object, as a JSON parser gives them: maps, lists, texts, numbers, booleans and
 *               {@code null}
 */
public record JsonObjectBody(Map<String, Object> fields) {

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	/** The record keeps a copy of the fields that nobody can change, with their order and their {@code null} values. */
	public JsonObjectBody {
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/**
	 * @param body the bytes of the body of a request
	 * @return the body; nothing when the bytes are no JSON object
	 */
	public static Optional<JsonObjectBody> parse(byte[] body) {
		try {
			return Optional.ofNullable(JSON.readValue(body, OBJECT)).map(JsonObjectBody::new);
		}
		catch (JacksonException notJsonObject) {
			return Optional.empty();
		}
	}

	@Override
	public String toString() {
		return "JsonObjectBody[fields=" + fields.size() + "]";
	}

}
