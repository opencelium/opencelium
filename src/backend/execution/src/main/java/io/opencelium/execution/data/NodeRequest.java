package io.opencelium.execution.data;

import java.util.Objects;

/**
 * The request that a node sent, as the engine gives it to the run at the end of the node: the 4 parts of the field
 * {@code request} of the node. The parts are from before the engine replaces the placeholders outside an expression. So a
 * part has the text <code>{token}</code> and never the value of that item, because each later node can read the part.
 *
 * @param path   the path parameters
 * @param query  the query parameters
 * @param header each header of the node that the request sends, and each value is a text. The names are as the node has
 *               them, and a reader finds each name in upper case and in lower case.
 * @param body   the body
 */
public record NodeRequest(RequestPart path, RequestPart query, RequestPart header, RequestPart body) {

	public NodeRequest {
		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(query, "query");
		Objects.requireNonNull(header, "header");
		Objects.requireNonNull(body, "body");
	}

}
