package io.opencelium.common.invoker;

import java.util.List;

/**
 * An operation of an invoker: 1 request and its responses.
 *
 * @param id          the ID of the operation
 * @param name        the name of the operation
 * @param description the description of the operation
 * @param request     the request
 * @param responses   the responses
 */
public record Operation(String id, String name, String description, Request request, List<Response> responses) {

	public Operation {
		responses = ModelSupport.copyOf(responses);
	}

}
