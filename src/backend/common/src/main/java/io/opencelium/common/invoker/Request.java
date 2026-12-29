package io.opencelium.common.invoker;

import java.util.List;

/** The request of an operation. */
public record Request(String method, String url, List<Parameter> params, List<Header> headers, Body schema) {

	public Request {
		params = ModelSupport.copyOf(params);
		headers = ModelSupport.copyOf(headers);
	}

}
