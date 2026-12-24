package io.opencelium.execution.path;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static java.util.Collections.unmodifiableMap;

/**
 * The response that a request client received, as a path of the invoker format reads it. The header names are as the
 * server sent them, and the body is text: the client decodes it with the charset of the header {@code Content-Type},
 * else with UTF-8, and a response without a body has an empty text. A header and the body can hold a credential, so
 * the text of the record shows only the status code.
 *
 * @param statusCode the status code of the response
 * @param headers    each header of the response by its name as the server sent it, with each of its values
 * @param body       the body as text; empty for a response without a body
 */
public record ReceivedResponse(int statusCode, Map<String, List<String>> headers, String body) {

	private static final int NO_STATUS_CODE = 0;

	public ReceivedResponse {
		Objects.requireNonNull(headers, "headers");
		Objects.requireNonNull(body, "body");
		Map<String, List<String>> copy = new LinkedHashMap<>();
		headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
		headers = unmodifiableMap(copy);
	}

	/**
	 * Makes a message that is no response, for example the request that a webhook received, readable for a path. The rules
	 * for its headers and for its body are the ones of a response. No path reads the status code, which is 0.
	 *
	 * @param headers each header by its name, with each of its values
	 * @param body    the body as text; empty for a message without a body
	 */
	public static ReceivedResponse withoutStatusCode(Map<String, List<String>> headers, String body) {
		return new ReceivedResponse(NO_STATUS_CODE, headers, body);
	}

	/** Only the status code: a header value and the body can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "ReceivedResponse[statusCode=" + statusCode + "]";
	}

}
