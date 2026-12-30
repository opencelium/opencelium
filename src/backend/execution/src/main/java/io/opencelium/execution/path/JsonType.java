package io.opencelium.execution.path;

import java.util.List;
import java.util.Map;

public enum JsonType {

	TEXT,

	NUMBER,

	BOOLEAN,

	OBJECT,

	ARRAY,

	/// Also for a place that the body does not have.
	NULL;

	static JsonType of(PathValue result) {
		return result instanceof PathValue.Found(Object value) ? ofValue(value) : NULL;
	}

	private static JsonType ofValue(Object value) {
		return switch (value) {
			case null -> NULL;
			case String _ -> TEXT;
			case Number _ -> NUMBER;
			case Boolean _ -> BOOLEAN;
			case Map<?, ?> _ -> OBJECT;
			case List<?> _ -> ARRAY;
			default -> throw new IllegalStateException("The path gave a value that is no JSON value.");
		};
	}

}
