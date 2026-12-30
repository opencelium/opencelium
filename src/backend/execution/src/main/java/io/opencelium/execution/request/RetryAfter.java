package io.opencelium.execution.request;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public sealed interface RetryAfter {

	static Optional<RetryAfter> of(String header) {
		throw new UnsupportedOperationException();
	}

	Duration waitFrom(Instant now);

	record Delay(Duration length) implements RetryAfter {

		@Override
		public Duration waitFrom(Instant now) {
			throw new UnsupportedOperationException();
		}

	}

	record Date(Instant end) implements RetryAfter {

		@Override
		public Duration waitFrom(Instant now) {
			throw new UnsupportedOperationException();
		}

	}

}
