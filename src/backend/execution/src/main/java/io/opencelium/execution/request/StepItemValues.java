package io.opencelium.execution.request;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * The values of the step items of 1 request, by item name: the text that the step reference of each step item found in
 * the response of its authentication step. A value can be a credential, for example a token, so the text of the value
 * type shows no value.
 *
 * @param values the value of each step item, by item name
 */
public record StepItemValues(Map<String, String> values) {

	/** Copies the values, so that the object does not change after its constructor. */
	public StepItemValues {
		// Not Map.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashMap stays fast then.
		values = Collections.unmodifiableMap(new HashMap<>(values));
	}

	/** Only the number of values: a value can be a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "StepItemValues[values=" + values.size() + "]";
	}

}
