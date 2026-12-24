package io.opencelium.execution.testsupport.fake;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Takes the role of the memory measure of the JVM: it gives the bytes that the current thread allocated. The test says
 * what a thread allocates, so no test needs the real memory.
 * <p>
 * An evaluation reads the measure at each part of a body that it parses, and also some times in the walk of a path. So
 * the number of reads tells a parse of a large body from a walk, and a test can act in the middle of a parse.
 */
public final class ThreadMemory implements LongSupplier {

	/** What the JVM gives when it cannot measure the memory. */
	private static final long NOT_AVAILABLE = -1;

	private final ThreadLocal<Long> allocated = ThreadLocal.withInitial(() -> 0L);

	/** The reads of all threads. */
	private final AtomicLong reads = new AtomicLong();

	private volatile StepAtARead step = new StepAtARead(0, () -> {
	});

	private volatile long bytesOfARead;

	private volatile boolean available = true;

	/** The current thread allocates this memory. */
	public void allocate(long bytes) {
		allocated.set(allocated.get() + bytes);
	}

	/**
	 * From now on, each thread allocates this memory before each read of the measure. So also an evaluation of a small
	 * body needs much memory.
	 */
	public void allocateBeforeEachRead(long bytes) {
		bytesOfARead = bytes;
	}

	/** From now on, the JVM cannot measure the memory: a management tool can switch the measure off at each time. */
	public void switchOff() {
		available = false;
	}

	/** @return the number of reads of the measure by all threads until now */
	public long reads() {
		return reads.get();
	}

	/**
	 * Does a step of the test 1 time, on the thread that does a read of the measure and before that read. The step can wait,
	 * and it can throw an exception. To be called when no thread reads the measure.
	 *
	 * @param number the number of the read from now on; 1 is the next one
	 */
	public void doAtRead(long number, Runnable step) {
		this.step = new StepAtARead(reads.get() + number, step);
	}

	/**
	 * Stops the thread that does a read of the measure, before that read. An interrupt does not end the stop, as in a long
	 * calculation between 2 checks of the limits. To be called when no thread reads the measure.
	 *
	 * @param number  the number of the read from now on; 1 is the next one
	 * @param release lets the thread go on
	 * @return a latch that opens when the thread stopped
	 */
	public CountDownLatch stopAtRead(long number, CountDownLatch release) {
		CountDownLatch stopped = new CountDownLatch(1);
		doAtRead(number, () -> {
			stopped.countDown();
			waitFor(release);
		});
		return stopped;
	}

	private static void waitFor(CountDownLatch release) {
		boolean interrupted = false;
		while (release.getCount() > 0) {
			try {
				release.await();
			}
			catch (InterruptedException stopped) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public long getAsLong() {
		StepAtARead next = step;
		if (reads.incrementAndGet() == next.read()) {
			next.step().run();
		}
		if (!available) {
			return NOT_AVAILABLE;
		}
		allocate(bytesOfARead);
		return allocated.get();
	}

	/** A step of the test at 1 read of the measure. */
	private record StepAtARead(long read, Runnable step) {

	}

}
