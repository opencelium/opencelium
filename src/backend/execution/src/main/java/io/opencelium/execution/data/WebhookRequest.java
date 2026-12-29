package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WebhookRequest(Map<String, ?> query, Map<String, List<String>> headers, String body) {

	public WebhookRequest {
		Objects.requireNonNull(query, "query");
		Objects.requireNonNull(headers, "headers");
		Objects.requireNonNull(body, "body");
	}

	/** Without the values, which can be credentials: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WebhookRequest[query=" + query.size() + ", headers=" + headers.size() + ", bodyLength=" + body.length()
				+ "]";
	}

}
