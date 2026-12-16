package io.opencelium.execution.request;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A request with each value of the connector, ready to send. The URL, a header and the body can hold a credential, so
 * the text of the record shows none of them.
 *
 * @param method  the HTTP method
 * @param uri     the URL with the path parameters and the query parameters
 * @param headers each header of the request, by header name
 * @param body    the body; {@code null} for a request without a body
 */
public record PreparedRequest(String method, URI uri, Map<String, String> headers, String body) {

	public PreparedRequest {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(uri, "uri");
		Objects.requireNonNull(headers, "headers");
		headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
	}

	/** Only the method: the URL, a header value and the body can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "PreparedRequest[method=" + method + "]";
	}

}
