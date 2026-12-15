package io.opencelium.core.connector.store;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * The body of the make of a connector, each field as the JSON form gives it: a {@link String} for a JSON text, a
 * {@link Number} for a JSON number, a {@link Boolean}, {@code null}, a {@link Map} for a JSON object and a
 * {@link java.util.List} for a JSON array. Nothing in it is examined yet: the body can break each rule of the body
 * table. Its text shows no value, because a value can be a protected value, and Spring writes the text of a request body
 * to the log.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
record MakeBody(Map<String, ?> fields) {

	/** The JSON object of the request is the map: the delegating creator reads no field named {@code fields}. */
	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	MakeBody {
		Objects.requireNonNull(fields, "fields");
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/** Only the number of fields: no name and no value. */
	@Override
	public String toString() {
		return "MakeBody[fields=" + fields.size() + "]";
	}

}
