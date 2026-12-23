package io.opencelium.execution.path;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * The limits of the evaluation of the paths of 1 response: the time limit of the request, and the memory that 1
 * evaluation of 1 path can allocate, which is {@value #MAX_ALLOCATED_BYTES} bytes. The memory is the number of bytes
 * that the evaluating thread allocated since the start of the path, also the bytes that it frees later, because a path
 * can build very much garbage fast. The number comes from a supplier that gives the bytes that the current thread
 * allocated, or -1 when the JVM cannot give them. The JVM gives the number for a platform thread only, and not for a
 * virtual thread, so the guard works on a platform thread of {@link EvaluationThreads}, and only there.
 * <p>
 * {@link #check()} is for the walk of the paths, which asks it in each access to the document, and it reads the clock
 * and the memory at every 256th call. {@link #checkNow()} reads both in each call. Once a limit has ended, it stays
 * ended, and each check gives its exception: {@link PathTimeLimitException} for the time, and
 * {@link PathMemoryLimitException} for the memory. When the JVM cannot give the memory of the thread, {@link
 * #startPath()} tells it, and the caller gives no result.
 * <p>
 * The class is for 1 thread only.
 */
final class EvaluationGuard {

	/** The memory that the evaluation of 1 path can allocate: 128 MB. */
	static final long MAX_ALLOCATED_BYTES = 128L * 1024 * 1024;

	private static final int CHECK_INTERVAL_MASK = 255;

	private static final Log LOG = LogFactory.getLog(EvaluationGuard.class);

	private static final AtomicBoolean WARNED = new AtomicBoolean();

	private final TimeLimit timeLimit;

	/** Gives the bytes that the current thread allocated; -1 when the JVM cannot give them. */
	private final LongSupplier allocatedBytes;

	/** The bytes that the thread had allocated at the start of the path; -1 outside the evaluation of a path. */
	private long allocatedAtStart = -1;

	private boolean timeEnded;

	private boolean memoryEnded;

	private int calls;

	/**
	 * @param timeLimit      the time limit of the request
	 * @param allocatedBytes gives the bytes that the current thread allocated, or -1; the guard calls it on the thread
	 *                       that evaluates the paths
	 */
	EvaluationGuard(TimeLimit timeLimit, LongSupplier allocatedBytes) {
		this.timeLimit = timeLimit;
		this.allocatedBytes = allocatedBytes;
	}

	/**
	 * A guard with another memory limit than {@value #MAX_ALLOCATED_BYTES} bytes.
	 *
	 * @param timeLimit         the time limit of the evaluations of 1 answer
	 * @param maxAllocatedBytes the memory that the evaluation of 1 path can allocate, in bytes
	 * @param allocatedBytes    gives the bytes that the current thread allocated, or -1; the guard calls it on the thread
	 *                          that evaluates the paths
	 */
	EvaluationGuard(TimeLimit timeLimit, long maxAllocatedBytes, LongSupplier allocatedBytes) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Starts the measure of the memory for 1 path. When the memory of the thread cannot be measured, it logs 1 warning
	 * for the JVM, and the caller gives no result.
	 *
	 * @return {@code false} when the JVM cannot give the allocated memory of the current thread
	 */
	boolean startPath() {
		long allocated = allocatedBytes.getAsLong();
		if (allocated < 0) {
			warnOnce();
			return false;
		}
		allocatedAtStart = allocated;
		memoryEnded = false;
		return true;
	}

	/** Ends the measure of the memory for the path, so that a later check does not count its bytes. */
	void endPath() {
		allocatedAtStart = -1;
		memoryEnded = false;
	}

	/**
	 * Reads the clock and the memory at every 256th call only, so that a check in each access of the walk costs
	 * little.
	 *
	 * @throws PathTimeLimitException   when the time limit has ended
	 * @throws PathMemoryLimitException when the evaluation of the path has allocated more than its limit
	 */
	void check() {
		if (timeEnded || memoryEnded || (++calls & CHECK_INTERVAL_MASK) == 0) {
			checkNow();
		}
	}

	/**
	 * @throws PathTimeLimitException   when the time limit has ended
	 * @throws PathMemoryLimitException when the evaluation of the path has allocated more than its limit
	 */
	void checkNow() {
		if (hasStopped()) {
			throw timeEnded ? new PathTimeLimitException() : new PathMemoryLimitException();
		}
	}

	/** @return {@code true} when the time limit or the memory limit has ended; the answer stays */
	boolean hasStopped() {
		if (!timeEnded) {
			timeEnded = timeLimit.hasEnded();
		}
		if (timeEnded) {
			return true;
		}
		if (!memoryEnded && allocatedAtStart >= 0) {
			long allocated = allocatedBytes.getAsLong();
			// A measure that is lost in the evaluation is a limit that has ended: there is no other fallback.
			memoryEnded = allocated < 0 || allocated - allocatedAtStart > MAX_ALLOCATED_BYTES;
		}
		return memoryEnded;
	}

	/** @return {@code true} when the time limit has ended */
	boolean hasTimeEnded() {
		return timeEnded;
	}

	private static void warnOnce() {
		if (WARNED.compareAndSet(false, true)) {
			LOG.warn("The JVM cannot measure the memory that a thread allocates, so the paths of the error conditions"
					+ " of a response are not evaluated, and no error condition on a path applies.");
		}
	}

}
