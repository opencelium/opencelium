package io.opencelium.execution.authentication;

import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.StepItemValues;

public interface LastRequest<R> {

	Set<String> itemNames();

	/** Must come from no protected value and no step value: the run compares this address before it reads one. */
	Optional<RequestAddress> address();

	/**
	 * The same object can get this call again: after a {@code 401}, and for the next page of a list. The implementation
	 * must refuse a final URL with another address than {@link #address()}, because a step value can move it.
	 */
	Result<R> send(StepItemValues stepValues);

	record Result<R>(R value, Answer answer) {

	}

	enum Answer {

		/** {@link #of} never gives it: the implementation must, so that the run ends the kept values that it used. */
		NOT_SENT,

		UNAUTHORIZED,

		OTHER;

		private static final int UNAUTHORIZED_STATUS_CODE = 401;

		public static Answer of(RequestOutcome.Reason reason, Integer statusCode) {
			return reason == RequestOutcome.Reason.STATUS_CODE && statusCode != null
					&& statusCode == UNAUTHORIZED_STATUS_CODE ? UNAUTHORIZED : OTHER;
		}

	}

}
