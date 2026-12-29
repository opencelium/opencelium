package io.opencelium.common.invoker;

import java.util.List;

/**
 * An operation of an invoker: 1 request and its responses. An authentication step is an operation too, so it has the
 * same components, but it has no pagination.
 *
 * @param pagination  how the operation gets a long list in pages; {@code null} when the file gives none, and for an
 *                    authentication step, whose response is not a list
 */
public record Operation(String id, String name, String description, Request request, Pagination pagination,
		List<Response> responses) {

	public Operation {
		responses = ModelSupport.copyOf(responses);
	}

}
