package io.opencelium.execution.path;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static java.util.Collections.unmodifiableMap;

public record ReceivedResponse(int statusCode, Map<String, List<String>> headers, String body) {

	private static final int NO_STATUS_CODE = 0;

	public ReceivedResponse {
		Objects.requireNonNull(headers, "headers");
		Objects.requireNonNull(body, "body");
		Map<String, List<String>> copy = new LinkedHashMap<>();
		headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
		headers = unmodifiableMap(copy);
	}

	public static ReceivedResponse withoutStatusCode(Map<String, List<String>> headers, String body) {
		return new ReceivedResponse(NO_STATUS_CODE, headers, body);
	}

	/** Without the headers and the body: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ReceivedResponse[statusCode=" + statusCode + "]";
	}

}
