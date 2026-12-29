package io.opencelium.common.invoker;

import java.util.List;

/** A response of an operation. */
public record Response(String status, List<Header> headers, Body schema, List<ErrorCondition> errorIfs) {

	public Response {
		headers = ModelSupport.copyOf(headers);
		errorIfs = ModelSupport.copyOf(errorIfs);
	}

}
