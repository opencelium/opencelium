package io.opencelium.core.variables.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record GlobalVariableBody(Map<String, Object> fields) {

	public GlobalVariableBody {
		// Not Map.copyOf: it refuses null, and a JSON null can be a correct value.
		fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
	}

	/** Without the names and the values: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableBody[fields=" + fields.size() + "]";
	}

}
