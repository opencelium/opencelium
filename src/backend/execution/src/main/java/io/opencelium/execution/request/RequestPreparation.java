package io.opencelium.execution.request;

/** The result of the preparation of a request: the prepared request, no address, or a new address. */
public sealed interface RequestPreparation {

	/**
	 * The address of the request is an accepted address.
	 *
	 * @param request the request with each value
	 */
	record Prepared(PreparedRequest request) implements RequestPreparation {

	}

	/** The URL of the request has no address. */
	record NoAddress() implements RequestPreparation {

	}

	/**
	 * The address of the request is not an accepted address.
	 *
	 * @param address the address of the request
	 */
	record NewAddress(RequestAddress address) implements RequestPreparation {

	}

}
