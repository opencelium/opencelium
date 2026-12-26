package io.opencelium.execution.engine.shared;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

/**
 * The pauses of 1 long work of a run that only calculates. Java takes no processor away from a virtual thread, so without
 * a pause this work holds the processor, and the threads of the other runs wait for its end. An object is for 1 thread.
 */
public final class Pauses {

	private static final long NANOS_BETWEEN_PAUSES = Duration.ofMillis(1).toNanos();

	/** The shortest time for which a thread gives its processor away. */
	private static final long NANOS_OF_A_PARK = 1;

	private long nanosAtLastPause = System.nanoTime();

	/**
	 * Pauses the current thread, but only after 1 millisecond of work since the last pause. So the work calls it after each
	 * small step. A pause has 2 parts, because each part alone lets some threads wait until the end of the work: a yield
	 * alone gives other threads no processor of 1 long work, and with a park alone, a new thread does not start when there
	 * is more long work than processors.
	 */
	public void letOtherRunsWork() {
		if (System.nanoTime() - nanosAtLastPause >= NANOS_BETWEEN_PAUSES) {
			LockSupport.parkNanos(NANOS_OF_A_PARK);
			Thread.yield();
			nanosAtLastPause = System.nanoTime();
		}
	}

}
