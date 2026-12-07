package io.opencelium.common.invoker;

import java.util.List;

/**
 * A response of an operation.
 *
 * @param status   an HTTP status code, a range such as {@code 2XX}, or {@code default}
 * @param headers  the headers
 * @param schema   the shape of the body, from the element {@code body}
 * @param errorIfs the error conditions
 */
public record Response(String status, List<Header> headers, Body schema, List<ErrorCondition> errorIfs) {

	public Response {
		headers = ModelSupport.copyOf(headers);
		errorIfs = ModelSupport.copyOf(errorIfs);
	}

}
