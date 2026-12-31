package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.RequestProxy;

/// The short forms of [RequestClient#send] for a test: what a form does not name is absent.
public final class ShortSends {

	private ShortSends() {
	}

	public static RequestOutcome send(RequestClient client, PreparedRequest request, RequestLimits limits) {
		return send(client, request, limits, List.of());
	}

	public static RequestOutcome send(RequestClient client, PreparedRequest request, RequestLimits limits,
			List<Response> responses) {
		return client.send(request, limits, responses, Optional.empty(), List.of(), List.of(), List.of());
	}

	public static RequestOutcome send(RequestClient client, PreparedRequest request, RequestLimits limits,
			List<Response> responses, RequestProxy proxy) {
		return client.send(request, limits, responses, Optional.of(proxy), List.of(), List.of(), List.of());
	}

	public static RequestOutcome send(RequestClient client, PreparedRequest request, RequestLimits limits,
			List<Response> responses, List<InvokerPath> valuePaths) {
		return client.send(request, limits, responses, Optional.empty(), valuePaths, List.of(), List.of());
	}

}
