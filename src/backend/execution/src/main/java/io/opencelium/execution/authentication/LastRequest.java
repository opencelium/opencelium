package io.opencelium.execution.authentication;

import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.StepItemValues;
import io.opencelium.execution.request.TooManyRequests;

public interface LastRequest<R> {

	Set<String> itemNames();

	/** Must come from no protected value and no step value: the run compares this address before it reads one. */
	Optional<RequestAddress> address();

	/**
	 * The same object can get this call again: after a {@code 401}, and for the next page of a list. The implementation
	 * must refuse a final URL with another address than {@link #address()}, because a step value can move it.
	 */
	Result<R> send(StepItemValues stepValues);

	/** Before the {@link #send} that follows a {@code 401}, and also before the new login for it. */
	default void beforeTheRepeatAfterUnauthorized() {
	}

	/** {@code refusal} is there also for a {@code 401} that can get the repeat: only the run knows if it gets it. */
	record Result<R>(R value, Answer answer, @Nullable TooManyRequests refusal) {

		public Result(R value, Answer answer) {
			this(value, answer, null);
		}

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
