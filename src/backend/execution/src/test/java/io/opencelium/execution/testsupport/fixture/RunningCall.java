package io.opencelium.execution.testsupport.fixture;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A call on its own thread, so that a test controls the order of 2 calls at the same time. The state of the thread tells
 * the test that the call waits.
 *
 * @param <T> what the call gives back
 */
public final class RunningCall<T> {

	private static final long LONGEST_WAIT_SECONDS = 10;

	private final FutureTask<T> call;

	private final Thread thread;

	private RunningCall(Callable<T> call) {
		this.call = new FutureTask<>(call);
		this.thread = Thread.ofPlatform().daemon().start(this.call);
	}

	public static <T> RunningCall<T> start(Callable<T> call) {
		return new RunningCall<>(call);
	}

	/** Returns when the call waits for another thread. The assertion fails for a call that ends without a wait. */
	public RunningCall<T> untilItWaits() {
		long start = System.nanoTime();
		while (!waits(thread)) {
			assertFalse(call.isDone(), "the call ended without a wait");
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					"the call waits for another thread");
			Thread.onSpinWait();
		}
		return this;
	}

	/** Returns when the call waits for another thread, or when it ended without a wait. */
	public RunningCall<T> untilItWaitsOrEnds() {
		long start = System.nanoTime();
		while (!call.isDone() && !waits(thread)) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					"the call waits for another thread or ends");
			Thread.onSpinWait();
		}
		return this;
	}

	/** @return {@code true} when the thread waits for another thread now, with or without a limit of its wait */
	static boolean waits(Thread thread) {
		Thread.State state = thread.getState();
		return state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING || state == Thread.State.BLOCKED;
	}

	/** Interrupts the thread of the call. */
	public void interrupt() {
		thread.interrupt();
	}

	public boolean hasEnded() {
		return call.isDone();
	}

	/**
	 * Waits for the end of the call, with a result or with a failure.
	 *
	 * @return {@code false} when the call did not end in 10 seconds; the test can then let it end
	 */
	public boolean endsInTime() throws InterruptedException {
		return endsIn(Duration.ofSeconds(LONGEST_WAIT_SECONDS));
	}

	/**
	 * Waits for the end of the call, with a result or with a failure.
	 *
	 * @return {@code false} when the call did not end in this time
	 */
	public boolean endsIn(Duration time) throws InterruptedException {
		return thread.join(time);
	}

	/**
	 * Waits for the end of the call, but only for a short time that the test chooses.
	 *
	 * @return {@code true} when the call is still open after this real time
	 */
	public boolean staysOpenFor(Duration time) throws InterruptedException {
		return !thread.join(time);
	}

	/** Waits for the end of the call, which must give a result. */
	public T result() throws Exception {
		return call.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS);
	}

	/** Waits for the end of the call, which must fail. */
	public Throwable failure() {
		return assertThrows(ExecutionException.class, this::result).getCause();
	}

}
