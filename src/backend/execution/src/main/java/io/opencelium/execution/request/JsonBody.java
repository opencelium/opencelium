package io.opencelium.execution.request;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.ValueType;

/**
 * The JSON text of the body of a request. The text is 1 JSON object with each top-level field that has a default value,
 * in the JSON type of the default value: a number for an integer or a number, {@code true} or {@code false} for a
 * boolean, and a text for a text, with each placeholder replaced by the value of its item. A field without a default
 * value is not in the object, so the object holds no nested object and no array. Only a body with a JSON media type
 * and the type {@code object} (the default) gives a text; each other body gives none.
 */
final class JsonBody {

	private static final String JSON_TYPE = "application/json";

	private static final String JSON_SUFFIX = "+json";

	private static final ObjectMapper JSON = new ObjectMapper();

	private JsonBody() {
	}

	/**
	 * @param body      the shape of the body of a request
	 * @param itemValue gives the text for the item name of a placeholder; it must not give {@code null}
	 * @return the JSON text of the body; empty for a body that is not JSON and for a body whose type is not
	 *         {@code object}
	 * @throws IllegalArgumentException when a default value has an incorrect placeholder; the message holds no part of
	 *                                  the text
	 */
	static Optional<String> of(Body body, Function<String, String> itemValue) {
		if (!isJson(body.contentType()) || body.type() != null && !ValueType.OBJECT.typeName().equals(body.type())) {
			return Optional.empty();
		}
		Map<String, Object> object = new LinkedHashMap<>();
		if (body.fields() != null) {
			for (Field field : body.fields()) {
				if (field.name() != null && field.value() != null) {
					jsonValue(field.value(), itemValue).ifPresent(value -> object.put(field.name(), value));
				}
			}
		}
		try {
			return Optional.of(JSON.writeValueAsString(object));
		}
		catch (JsonProcessingException failure) {
			// No cause: the text of the exception can hold a value of the body.
			throw new IllegalStateException("The body of the request cannot be written as JSON.");
		}
	}

	/** @return {@code true} for {@code application/json} and each media type with the suffix {@code +json} */
	private static boolean isJson(String contentType) {
		if (contentType == null) {
			return false;
		}
		String mediaType = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
		return mediaType.equals(JSON_TYPE) || mediaType.endsWith(JSON_SUFFIX);
	}

	/** The default value in its JSON type; empty for a value of no type that a field has. */
	private static Optional<Object> jsonValue(Object value, Function<String, String> itemValue) {
		if (value instanceof String text) {
			return Optional.of(PlaceholderText.replacePlaceholders(text, itemValue));
		}
		if (value instanceof BigDecimal || value instanceof Boolean) {
			return Optional.of(value);
		}
		return Optional.empty();
	}

}
