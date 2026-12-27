package io.opencelium.execution.testsupport.fixture;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A place where a thread of a test stops until the test lets it go on. After that, no thread stops there again. */
public final class StopPoint implements Runnable {

	private static final long LONGEST_WAIT_SECONDS = 20;

	private final CountDownLatch reached = new CountDownLatch(1);

	private final CountDownLatch mayGoOn = new CountDownLatch(1);

	/** The last thread that came here. */
	private volatile Thread stopped;

	/** Stops the current thread. */
	@Override
	public void run() {
		stopped = Thread.currentThread();
		reached.countDown();
		await(mayGoOn, "the test lets the thread go on");
	}

	/** Stops the current thread, as {@link #run()} does, for work that an interrupt can end. */
	public void runUntilAnInterrupt() throws InterruptedException {
		stopped = Thread.currentThread();
		reached.countDown();
		assertTrue(mayGoOn.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "the test lets the thread go on");
	}

	/** Returns when a thread stops here. */
	public void awaitTheThread() {
		await(reached, "a thread comes to the stop point");
	}

	/**
	 * Returns when a thread stops here, as {@link #awaitTheThread()} does, but the current thread does not wait: it looks
	 * again and again. So a test that looks for a wait of the current thread does not find this one.
	 */
	public void lookUntilTheThreadIsHere() {
		long start = System.nanoTime();
		while (!isReached()) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					"a thread comes to the stop point");
			Thread.onSpinWait();
		}
	}

	/** @return {@code true} when a thread came here before this call */
	public boolean isReached() {
		return reached.getCount() == 0;
	}

	public void letItGoOn() {
		mayGoOn.countDown();
	}

	/** Lets the only thread that stopped here go on, and returns after its end. So the test sees all of its work. */
	public void letItGoOnToItsEnd() throws InterruptedException {
		letItGoOn();
		// This form of the join returns only after the JVM woke each other thread that waits for the end of a platform thread.
		stopped.join(TimeUnit.SECONDS.toMillis(LONGEST_WAIT_SECONDS));
		assertFalse(stopped.isAlive(), "the thread that stopped here ends");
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
