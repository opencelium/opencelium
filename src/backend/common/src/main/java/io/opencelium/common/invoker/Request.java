package io.opencelium.common.invoker;

import java.util.List;

/**
 * The request of an operation.
 *
 * @param method  the HTTP method
 * @param url     the URL without a query string
 * @param params  the parameters
 * @param headers the headers
 * @param schema  the shape of the body, from the element {@code body}
 */
public record Request(String method, String url, List<Parameter> params, List<Header> headers, Body schema) {

	public Request {
		params = ModelSupport.copyOf(params);
		headers = ModelSupport.copyOf(headers);
	}

}
