package io.opencelium.execution.path;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * Only for the thread that evaluates, because {@code allocatedBytes} measures its caller. A limit that has ended stays
 * ended at least until the end of the path: after {@link #hasStopped}, a later check must still give the exception.
 */
final class EvaluationGuard {

	/** Also counts memory that is free again, because the JVM measures only what a thread allocated. */
	static final long MAX_ALLOCATED_BYTES = 128L * 1024 * 1024;

	/** 256 longer texts between 2 checks can use too much time or memory, so each of them needs its own check. */
	static final int LONG_TEXT = 10_000;

	private static final int CHECK_INTERVAL_MASK = 255;

	private static final long NOT_MEASURED = -1;

	private static final Log LOG = LogFactory.getLog(EvaluationGuard.class);

	private static final AtomicBoolean WARNED = new AtomicBoolean();

	private final TimeLimit timeLimit;

	private long maxAllocatedBytes;

	private long maxBytesWithParses;

	private final LongSupplier allocatedBytes;

	private final boolean countsAllParts;

	private long allocatedAtStart;

	private boolean timeEnded;

	private boolean memoryEnded;

	private boolean comparisonEnded;

	private int calls;

	private int intervalMask = CHECK_INTERVAL_MASK;

	EvaluationGuard(TimeLimit timeLimit, LongSupplier allocatedBytes) {
		this(timeLimit, MAX_ALLOCATED_BYTES, allocatedBytes);
	}

	EvaluationGuard(TimeLimit timeLimit, long maxAllocatedBytes, LongSupplier allocatedBytes) {
		this(timeLimit, maxAllocatedBytes, maxAllocatedBytes, allocatedBytes, false);
	}

	private EvaluationGuard(TimeLimit timeLimit, long maxAllocatedBytes, long maxBytesWithParses,
			LongSupplier allocatedBytes, boolean countsAllParts) {
		this.timeLimit = timeLimit;
		this.maxAllocatedBytes = maxAllocatedBytes;
		this.maxBytesWithParses = maxBytesWithParses;
		this.allocatedBytes = allocatedBytes;
		this.countsAllParts = countsAllParts;
		// A guard that counts all parts starts its measure here, so the thread that evaluates must make it.
		this.allocatedAtStart = countsAllParts ? allocatedBytes.getAsLong() : NOT_MEASURED;
	}

	static EvaluationGuard ofAllParts(TimeLimit timeLimit, long maxAllocatedBytes, LongSupplier allocatedBytes) {
		return ofAllParts(timeLimit, maxAllocatedBytes, maxAllocatedBytes, allocatedBytes);
	}

	static EvaluationGuard ofAllParts(TimeLimit timeLimit, long maxAllocatedBytes, long maxBytesWithParses,
			LongSupplier allocatedBytes) {
		return new EvaluationGuard(timeLimit, maxAllocatedBytes, maxBytesWithParses, allocatedBytes, true);
	}

	/** As if this evaluation did the parse. The small part of the first step stays while the full limit has more. */
	void countParse(long bytes) {
		maxBytesWithParses -= bytes;
		maxAllocatedBytes = Math.min(maxAllocatedBytes, maxBytesWithParses);
		checkNow();
	}

	long allocatedBytes() {
		return allocatedBytes.getAsLong() - allocatedAtStart;
	}

	/** {@code false} when the JVM cannot measure the memory: the caller must then give no result. */
	boolean startPath() {
		if (!countsAllParts) {
			allocatedAtStart = allocatedBytes.getAsLong();
			memoryEnded = false;
		}
		if (allocatedAtStart < 0) {
			warnOnce();
			return false;
		}
		return true;
	}

	void endPath() {
		if (!countsAllParts) {
			allocatedAtStart = NOT_MEASURED;
			memoryEnded = false;
		}
		comparisonEnded = false;
		intervalMask = CHECK_INTERVAL_MASK;
	}

	/**
	 * The answer does not tell it: at the limit, a path of a request gives no result and no exception. {@code false}
	 * without a measure from the start, because a new start has none either.
	 */
	boolean needsMoreMemory() {
		return memoryEnded
				|| allocatedAtStart >= 0 && allocatedBytes.getAsLong() - allocatedAtStart > maxAllocatedBytes;
	}

	void checkEachCall() {
		intervalMask = 0;
	}

	void check() {
		if (timeEnded || memoryEnded || comparisonEnded || (++calls & intervalMask) == 0) {
			checkNow();
		}
	}

	void checkNow() {
		checkBefore(0);
	}

	void checkBefore(long nextBytes) {
		if (hasStopped(nextBytes)) {
			if (comparisonEnded) {
				throw new PathComparisonLimitException();
			}
			throw timeEnded ? new PathTimeLimitException() : new PathMemoryLimitException();
		}
	}

	void endAtComparison() {
		comparisonEnded = true;
		throw new PathComparisonLimitException();
	}

	boolean hasStopped(long nextBytes) {
		if (comparisonEnded) {
			return true;
		}
		if (!timeEnded) {
			timeEnded = timeLimit.hasEnded() || Thread.currentThread().isInterrupted();
		}
		if (timeEnded) {
			return true;
		}
		if (!memoryEnded && allocatedAtStart >= 0) {
			long allocated = allocatedBytes.getAsLong();
			// A measure that is lost during the evaluation is an ended limit, because nothing else limits the memory.
			memoryEnded = allocated < 0 || allocated - allocatedAtStart + nextBytes > maxAllocatedBytes;
		}
		return memoryEnded;
	}

	boolean hasTimeEnded() {
		return timeEnded;
	}

	private static void warnOnce() {
		if (WARNED.compareAndSet(false, true)) {
			LOG.warn("The JVM cannot measure the memory that a thread allocates, so the paths of the error conditions"
					+ " of a response are not evaluated, and no error condition on a path applies. In a run, each path"
					+ " of a response gives the error of the memory limit.");
		}
	}

}
