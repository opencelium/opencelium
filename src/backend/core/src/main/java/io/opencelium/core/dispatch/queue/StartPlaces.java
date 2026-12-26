package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import io.opencelium.core.dispatch.StartsBusyException;

/**
 * Limits the starts of workflows that this process does at the same time. A start can hold some hundred megabytes, from
 * the read of the workflow until the engine opened the job message, and {@link WaitingRuns} counts a job message only
 * after core made it.
 */
@Component
class StartPlaces {

	private static final int MAX_PARALLEL_STARTS = 2;

	/**
	 * The longest wait of a start for a free place. A start that waits holds its request thread, and nothing limits the
	 * number of these starts, so the wait must be short.
	 */
	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private final Semaphore places;

	private final Duration maxWait;

	/** The places of the application, given in the order of arrival, so that no later start goes before an earlier one. */
	StartPlaces() {
		this(new Semaphore(MAX_PARALLEL_STARTS, true), MAX_WAIT);
	}

	/**
	 * @param places  the places: a start takes 1 place and gives it back when it ends
	 * @param maxWait the longest wait of a start for a free place
	 */
	StartPlaces(Semaphore places, Duration maxWait) {
		this.places = places;
		this.maxWait = maxWait;
	}

	/**
	 * Does the start in a place of its own, and gives the place back at its end, also after an exception.
	 *
	 * @param start the full start of a workflow
	 * @return the result of the start
	 * @throws StartsBusyException when no place got free in time, or when the thread was interrupted during the wait; the
	 *                             start did not run
	 */
	<T> T inAPlace(Supplier<T> start) {
		if (!takeAPlace()) {
			throw new StartsBusyException();
		}
		try {
			return start.get();
		}
		finally {
			places.release();
		}
	}

	private boolean takeAPlace() {
		try {
			return places.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

}
