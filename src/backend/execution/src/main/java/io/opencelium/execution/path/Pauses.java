package io.opencelium.execution.path;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

/**
 * Java takes no processor away from a virtual thread, so long work that only calculates must pause. If not, the threads
 * of the other runs wait for its end.
 */
public final class Pauses {

	private static final long NANOS_BETWEEN_PAUSES = Duration.ofMillis(1).toNanos();

	private static final long NANOS_OF_A_PARK = 1;

	private long nanosAtLastPause = System.nanoTime();

	/**
	 * Each of the 2 parts alone lets some threads wait until the end of the work. A yield alone gives other threads no
	 * processor of 1 long work. With a park alone, a new thread does not start when there is more long work than
	 * processors.
	 */
	public void letOtherRunsWork() {
		if (System.nanoTime() - nanosAtLastPause >= NANOS_BETWEEN_PAUSES) {
			LockSupport.parkNanos(NANOS_OF_A_PARK);
			Thread.yield();
			nanosAtLastPause = System.nanoTime();
		}
	}

}
