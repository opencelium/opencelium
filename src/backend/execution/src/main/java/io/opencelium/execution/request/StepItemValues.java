package io.opencelium.execution.request;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public record StepItemValues(Map<String, String> values) {

	public StepItemValues {
		// Not Map.copyOf: a person can choose many names with 1 hash code, and only a HashMap stays fast then.
		values = Collections.unmodifiableMap(new HashMap<>(values));
	}

	/** Without the values, which can be credentials: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "StepItemValues[values=" + values.size() + "]";
	}

}
