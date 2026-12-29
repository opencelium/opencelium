package io.opencelium.core.connector.values;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ShownValues(Map<String, String> values, List<String> missing) {

	public ShownValues {
		values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
		missing = List.copyOf(missing);
	}

	/** Only the counts: a log line can show this text, and a public value can be an address. */
	@Override
	public String toString() {
		return "ShownValues[values=" + values.size() + ", missing=" + missing.size() + "]";
	}

}
