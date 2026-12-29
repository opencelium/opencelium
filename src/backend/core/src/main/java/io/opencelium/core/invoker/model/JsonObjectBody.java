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

public record JsonObjectBody(Map<String, Object> fields) {

	/**
	 * Jackson refuses more than 500 levels by default. This also limits the recursion of the reader of the JSON form,
	 * which runs before the check of the depth.
	 */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		// A default value must keep each digit.
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {
	};

	public JsonObjectBody {
		// Not Map.copyOf: a field can be null.
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	public static Optional<JsonObjectBody> parse(byte[] body) {
		try {
			return Optional.ofNullable(JSON.readValue(body, OBJECT)).map(JsonObjectBody::new);
		}
		catch (JacksonException notJsonObject) {
			return Optional.empty();
		}
	}

	/** Without the fields: a value of the body can be a credential. */
	@Override
	public String toString() {
		return "JsonObjectBody[fields=" + fields.size() + "]";
	}

}
