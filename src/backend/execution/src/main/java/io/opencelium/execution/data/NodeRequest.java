package io.opencelium.execution.data;

import java.util.Objects;

/** From before the engine replaces the placeholders: the value of an item can be a credential. */
public record NodeRequest(RequestPart path, RequestPart query, RequestPart header, RequestPart body) {

	public NodeRequest {
		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(query, "query");
		Objects.requireNonNull(header, "header");
		Objects.requireNonNull(body, "body");
	}

}
