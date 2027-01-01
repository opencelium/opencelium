package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

@Component
final class QueueSignal {

	/** A signal without a wait at this moment ends the next wait at once, so no signal gets lost. */
	private final Semaphore signals = new Semaphore(0);

	void give() {
		signals.release();
	}

	void await(Duration longest) throws InterruptedException {
		if (signals.tryAcquire(longest.toNanos(), TimeUnit.NANOSECONDS)) {
			signals.drainPermits();
		}
	}

}
