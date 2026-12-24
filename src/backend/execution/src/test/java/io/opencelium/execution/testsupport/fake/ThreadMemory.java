package io.opencelium.execution.testsupport.fake;

import java.util.function.LongSupplier;

/**
 * Takes the role of the memory measure of the JVM: it gives the bytes that the current thread allocated. The test says
 * what a thread allocates, so no test needs the real memory.
 */
public final class ThreadMemory implements LongSupplier {

	/** What the JVM gives when it cannot measure the memory. */
	private static final long NOT_AVAILABLE = -1;

	private final ThreadLocal<Long> allocated = ThreadLocal.withInitial(() -> 0L);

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

	@Override
	public long getAsLong() {
		if (!available) {
			return NOT_AVAILABLE;
		}
		allocate(bytesOfARead);
		return allocated.get();
	}

}
