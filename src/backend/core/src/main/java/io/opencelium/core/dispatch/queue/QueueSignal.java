package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import io.opencelium.core.monitoring.RunEndListener;

/**
 * Wakes the {@link RunQueue} when a run can possibly get its turn now: after a start, after the end of a run and after a
 * turn. It is an object of its own, because the queue uses the transport, and the engine behind the transport reports the
 * end of a run. So the reports cannot use the queue itself.
 * <p>
 * The end of a run gives 2 signals. The report of the engine gives the place back, and a run of another workflow can use it.
 * The next run of the same workflow possibly waits until the end is in the database, which comes later.
 */
@Component
final class QueueSignal implements RunEndListener {

	private final Semaphore signals = new Semaphore(0);

	/** Ends the wait of the queue. Without a wait at this moment, the next one ends at once, so no signal gets lost. */
	void give() {
		signals.release();
	}

	@Override
	public void endIsStored() {
		give();
	}

	/**
	 * Waits for a signal. All signals until the end of the wait are 1 signal, because 1 look into the queue is sufficient for
	 * them.
	 *
	 * @param longest the end of a wait without a signal
	 */
	void await(Duration longest) throws InterruptedException {
		if (signals.tryAcquire(longest.toNanos(), TimeUnit.NANOSECONDS)) {
			signals.drainPermits();
		}
	}

}
