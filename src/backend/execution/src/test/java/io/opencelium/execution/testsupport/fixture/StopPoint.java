package io.opencelium.execution.testsupport.fixture;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A place where a thread of a test stops until the test lets it go on. After that, no thread stops there again. */
public final class StopPoint implements Runnable {

	private static final long LONGEST_WAIT_SECONDS = 20;

	private final CountDownLatch reached = new CountDownLatch(1);

	private final CountDownLatch mayGoOn = new CountDownLatch(1);

	/** Stops the current thread. */
	@Override
	public void run() {
		reached.countDown();
		await(mayGoOn, "the test lets the thread go on");
	}

	/** Returns when a thread stops here. */
	public void awaitTheThread() {
		await(reached, "a thread comes to the stop point");
	}

	/** @return {@code true} when a thread came here before this call */
	public boolean isReached() {
		return reached.getCount() == 0;
	}

	public void letItGoOn() {
		mayGoOn.countDown();
	}

	private static void await(CountDownLatch latch, String description) {
		try {
			assertTrue(latch.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), description);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new AssertionError("The thread was interrupted before this: " + description, interrupted);
		}
	}

}
