package io.opencelium.core.variables.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The JSON body of a request to a global variable, each field as the JSON form gives it: a {@link String} for a JSON
 * text, a {@link Number} with each digit of a JSON number, a {@link Boolean}, {@code null}, a {@link Map} for a JSON
 * object and a {@link java.util.List} for a JSON array. Nothing in it is examined yet. Its text shows no field, because
 * a log line can show the text and must not hold the value of a global variable.
 *
 * @param fields each field of the body, by field name; a JSON {@code null} stays a {@code null} value
 */
public record GlobalVariableBody(Map<String, Object> fields) {

	/** The record keeps a copy of the fields that nobody can change, with their order and their {@code null} values. */
	public GlobalVariableBody {
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/** Only the number of fields: no name and no value. */
	@Override
	public String toString() {
		return "GlobalVariableBody[fields=" + fields.size() + "]";
	}

}
