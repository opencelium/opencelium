package io.opencelium.core.dispatch;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

/**
 * Limits the starts of workflows that this process does at the same time.
 */
@Component
class StartPlaces {

	private final Semaphore places;

	private final Duration maxWait;

	StartPlaces() {
		this(new Semaphore(2, true), Duration.ofSeconds(5));
	}

	StartPlaces(Semaphore places, Duration maxWait) {
		this.places = places;
		this.maxWait = maxWait;
	}

	<T> T inAPlace(Supplier<T> start) {
		throw new UnsupportedOperationException();
	}

}
