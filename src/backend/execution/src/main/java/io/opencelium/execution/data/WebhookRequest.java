package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The start data of a run: the request that a webhook received. Its headers and its body follow the same rules as the
 * ones of a response.
 *
 * @param query   the JSON value of each query parameter, by its name; empty for a request without a query parameter
 * @param headers each header by its name as the sender gave it, with each of its values
 * @param body    the body as text; empty for a request without a body. The header {@code Content-Type} says if a path can
 *                read it.
 */
public record WebhookRequest(Map<String, ?> query, Map<String, List<String>> headers, String body) {

	public WebhookRequest {
		Objects.requireNonNull(query, "query");
		Objects.requireNonNull(headers, "headers");
		Objects.requireNonNull(body, "body");
	}

	/** Only the numbers: a parameter, a header and the body can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "WebhookRequest[query=" + query.size() + ", headers=" + headers.size() + ", bodyLength=" + body.length()
				+ "]";
	}

}
