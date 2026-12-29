package io.opencelium.execution.authentication;

import java.util.List;

import io.opencelium.execution.request.RequestAddress;

/** The outcome of the run of a connector test: the sent requests, no address, or a new address. */
public sealed interface RunOutcome {

	/** The run sent its requests, up to a request that a value makes incorrect. */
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

	/** The address of a request of the run is not an accepted address of the connector. The run sent no request. */
	record NewAddress(RequestAddress address) implements RunOutcome, Refusal {

	}

}
