package io.opencelium.execution.request;

/** Sends 1 prepared request with the limits of 1 request, follows no redirect, and gives the outcome. */
public final class RequestClient {

	/**
	 * @param request the prepared request
	 * @param limits  the limits of the request
	 * @return the reason and the status code of the response
	 */
	public RequestOutcome send(PreparedRequest request, RequestLimits limits) {
		throw new UnsupportedOperationException();
	}

}
