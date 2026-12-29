package io.opencelium.common.invoker;

import java.util.List;

public record Operation(String id, String name, String description, Request request, Pagination pagination,
		List<Response> responses) {

	public Operation {
		responses = ModelSupport.copyOf(responses);
	}

}
