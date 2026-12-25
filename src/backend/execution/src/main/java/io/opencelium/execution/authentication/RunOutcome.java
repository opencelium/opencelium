package io.opencelium.execution.authentication;

import java.util.List;

import io.opencelium.execution.request.RequestAddress;

/** The outcome of the run of a connector test: the sent requests, no address, or a new address. */
public sealed interface RunOutcome {

	/**
	 * The run sent its requests, up to a request that a value makes incorrect.
	 *
	 * @param requests each sent request in its order, and each authentication step that a kept value made unnecessary,
	 *                 as a kept step at its place in the order of the step references; the last one is the first failed
	 *                 authentication step, or the request of the operation. A request that a value makes incorrect did not
	 *                 go out, and it is the last one, with the reason {@code INCORRECT_VALUE}. After a repeat because of
	 *                 the status code 401 of a kept value, the requests of the first attempt come first, and the requests
	 *                 of the repeat follow.
	 */
	record Sent(List<SentRequest> requests) implements RunOutcome {

		/** Copies the list, so that the outcome does not change after its constructor. */
		public Sent {
			requests = List.copyOf(requests);
		}

	}

	/**
	 * A request of the run has no address, also the final URL of a request whose address a step value moved. The run
	 * sent no request after it.
	 */
	record NoAddress() implements RunOutcome, Refusal {

	}

	/**
	 * The address of a request of the run is not an accepted address of the connector. The run sent no request.
	 *
	 * @param address the address of the request
	 */
	record NewAddress(RequestAddress address) implements RunOutcome, Refusal {

	}

}
