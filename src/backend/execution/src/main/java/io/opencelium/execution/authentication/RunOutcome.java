package io.opencelium.execution.authentication;

import java.util.List;

import io.opencelium.execution.request.RequestAddress;

public sealed interface RunOutcome {

	record Sent(List<SentRequest> requests) implements RunOutcome {

		public Sent {
			requests = List.copyOf(requests);
		}

	}

	/** Steps can have gone out before, because a step value can move the address of a later URL. */
	record NoAddress() implements RunOutcome, Refusal {

	}

	record NewAddress(RequestAddress address) implements RunOutcome, Refusal {

	}

}
