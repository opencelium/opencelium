package io.opencelium.common.invoker;

import java.util.List;

public record Request(String method, String url, List<Parameter> params, List<Header> headers, Body schema) {

	public Request {
		params = ModelSupport.copyOf(params);
		headers = ModelSupport.copyOf(headers);
	}

}
