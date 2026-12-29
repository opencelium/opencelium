package io.opencelium.core.connector.store;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonCreator;

record MakeBody(Map<String, ?> fields) {

	@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
	MakeBody {
		Objects.requireNonNull(fields, "fields");
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/** Only the number of fields: Spring writes the text of a request body to the log. */
	@Override
	public String toString() {
		return "MakeBody[fields=" + fields.size() + "]";
	}

}
