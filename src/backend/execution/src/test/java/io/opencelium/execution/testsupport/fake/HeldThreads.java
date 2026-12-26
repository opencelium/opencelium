package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Makes the threads of the runs and of their branches, and holds each of them until the test lets it go on. So a test sees
 * what the engine does before the thread of a run and what the thread does, and it waits for no time. The thread of a run
 * can make the threads of its branches.
 */
public final class HeldThreads implements ThreadFactory {

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private final CountDownLatch mayGoOn = new CountDownLatch(1);

	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	private volatile Throwable failure;

	@Override
	public Thread newThread(Runnable task) {
		Thread thread = Thread.ofVirtual()
			.uncaughtExceptionHandler((_, thrown) -> failure = thrown)
			.unstarted(() -> {
				awaitTheTest();
				task.run();
			});
		threads.add(thread);
		return thread;
	}

	/** @return the number of the threads until now: 1 for each run and for each branch that the application made */
	public int number() {
		return threads.size();
	}

	/**
	 * Lets each thread go on, also each one that they make, and returns after the end of all of them. A thread that fails
	 * gives an assertion error.
	 */
	public void runToTheEnd() throws InterruptedException {
		mayGoOn.countDown();
		// A thread makes its branches before its end, so the list is complete when the look at its last thread ends.
		for (int i = 0; i < threads.size(); i++) {
			assertTrue(threads.get(i).join(LONGEST_WAIT), "the thread of a run or of a branch ends");
		}
		if (failure != null) {
			throw new AssertionError("The thread of a run failed.", failure);
		}
	}

	private void awaitTheTest() {
		try {
			mayGoOn.await();
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException("The thread was interrupted before the test let it go on.", interrupted);
		}
	}

}
