package io.opencelium.common.transport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record RunStartData(Map<String, List<String>> query, Map<String, List<String>> headers, String body) {

	public RunStartData {
		query = copyOf(query);
		headers = copyOf(headers);
		Objects.requireNonNull(body, "body");
	}

	/// Without the values, which can be credentials: a log line can show the text of a record.
	@Override
	public String toString() {
		return "RunStartData[query=" + query.size() + ", headers=" + headers.size() + ", bodyLength=" + body.length()
				+ "]";
	}

	private static Map<String, List<String>> copyOf(Map<String, List<String>> values) {
		Map<String, List<String>> copy = new LinkedHashMap<>();
		values.forEach((name, ofTheName) -> copy.put(name, List.copyOf(ofTheName)));
		return Collections.unmodifiableMap(copy);
	}

}
