package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import io.opencelium.core.monitoring.RunEndListener;

@Component
final class QueueSignal implements RunEndListener {

	/** A signal without a wait at this moment ends the next wait at once, so no signal gets lost. */
	private final Semaphore signals = new Semaphore(0);

	void give() {
		signals.release();
	}

	/**
	 * The report of the end gives a signal too, but the next run of the same workflow can wait until this end is in the
	 * database.
	 */
	@Override
	public void endIsStored() {
		give();
	}

	void await(Duration longest) throws InterruptedException {
		if (signals.tryAcquire(longest.toNanos(), TimeUnit.NANOSECONDS)) {
			signals.drainPermits();
		}
	}

}
