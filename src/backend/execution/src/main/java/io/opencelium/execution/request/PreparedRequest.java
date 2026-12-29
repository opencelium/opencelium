package io.opencelium.execution.request;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record PreparedRequest(String method, URI uri, Map<String, String> headers, String body) {

	public PreparedRequest {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(uri, "uri");
		Objects.requireNonNull(headers, "headers");
		headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
	}

	/** Only the method, because each other part can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "PreparedRequest[method=" + method + "]";
	}

}
