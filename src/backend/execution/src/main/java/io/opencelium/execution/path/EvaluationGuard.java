package io.opencelium.execution.path;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * The limits of the evaluation of the paths of 1 response: the time limit, and the memory that the evaluation can
 * allocate. The memory is the number of bytes that the evaluating thread allocated since the start of the measure, also
 * the bytes that it frees later, because a path can build very much garbage fast. There are 2 measures:
 * <ul>
 * <li>A guard of {@link #ofAllParts} counts all that the evaluation allocates: the parse of the body, the walk of each
 * path and each text. Each evaluation of a run has it, and also an evaluation of a request that has only a small part of
 * the memory. When an evaluation reads a JSON value that another one parsed, {@link #countParse} adds that parse.</li>
 * <li>A guard of a constructor counts each path alone, and not the parse of the body. An evaluation of a request has it,
 * with {@value #MAX_ALLOCATED_BYTES} bytes for each path, when it has the memory of its full limit.</li>
 * </ul>
 * The number comes from a supplier that gives the bytes that the current thread allocated, or -1 when the JVM cannot
 * give them. The JVM gives the number for a platform thread only, and not for a virtual thread, so the guard works on a
 * platform thread of {@link EvaluationThreads}, and only there.
 * <p>
 * {@link #check()} is for the walk of the paths, which asks it in each access to the document, and it reads the clock
 * and the memory at every 256th call. {@link #checkNow()} reads both in each call, and {@link #checkBefore} also counts
 * the memory that its caller uses next. Once a limit has ended, it stays ended, and each check gives its exception:
 * {@link PathTimeLimitException} for the time, and {@link PathMemoryLimitException} for the memory. An interrupt of the
 * evaluating thread ends the time too: its caller does not wait any more, or the application stops the threads. When the
 * JVM cannot give the memory of the thread, {@link #startPath()} tells it, and the caller gives no value.
 * {@link #endAtComparison()} ends the evaluation of 1 path at a value that is above a limit of {@link ComparedValues},
 * and each later check then gives {@link PathComparisonLimitException}.
 * <p>
 * The class is for 1 thread only.
 */
final class EvaluationGuard {

	/** The memory that the evaluation of 1 path can allocate for an operation of a request: 128 MB. */
	static final long MAX_ALLOCATED_BYTES = 128L * 1024 * 1024;

	/**
	 * A text with more characters has its own check before a comparison, a search or a copy, which reads the full text:
	 * 256 of them between 2 checks can use too much time or memory.
	 */
	static final int LONG_TEXT = 10_000;

	private static final int CHECK_INTERVAL_MASK = 255;

	private static final long NOT_MEASURED = -1;

	private static final Log LOG = LogFactory.getLog(EvaluationGuard.class);

	private static final AtomicBoolean WARNED = new AtomicBoolean();

	private final TimeLimit timeLimit;

	/** The memory that the thread can allocate. */
	private long maxAllocatedBytes;

	/** What the limit of the evaluation leaves after each {@link #countParse}. The thread can have less memory. */
	private long maxBytesWithParses;

	/** Gives the bytes that the current thread allocated; -1 when the JVM cannot give them. */
	private final LongSupplier allocatedBytes;

	/** The measure counts all parts of the evaluation together, and not each path alone. */
	private final boolean countsAllParts;

	/**
	 * The bytes that the thread had allocated at the start of the measure; negative without a measure: when the JVM cannot
	 * give the bytes, and between 2 paths when each path counts alone.
	 */
	private long allocatedAtStart;

	private boolean timeEnded;

	private boolean memoryEnded;

	private boolean comparisonEnded;

	private int calls;

	/** A call whose number has no bit of the mask reads the clock and the memory. */
	private int intervalMask = CHECK_INTERVAL_MASK;

	/**
	 * A guard for an operation of a request, with the memory limit of {@value #MAX_ALLOCATED_BYTES} bytes.
	 *
	 * @param timeLimit      the time limit of the request
	 * @param allocatedBytes gives the bytes that the current thread allocated, or -1; the guard calls it on the thread
	 *                       that evaluates the paths
	 */
	EvaluationGuard(TimeLimit timeLimit, LongSupplier allocatedBytes) {
		this(timeLimit, MAX_ALLOCATED_BYTES, allocatedBytes);
	}

	/**
	 * A guard that counts the memory of each path alone.
	 *
	 * @param timeLimit         the time limit of all paths together
	 * @param maxAllocatedBytes the memory that the evaluation of 1 path can allocate, in bytes
	 * @param allocatedBytes    gives the bytes that the current thread allocated, or -1; the guard calls it on the thread
	 *                          that evaluates the paths
	 */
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
		this.allocatedAtStart = countsAllParts ? allocatedBytes.getAsLong() : NOT_MEASURED;
	}

	/**
	 * A guard that counts all that the current thread allocates from now on. So the thread that evaluates makes it, at the
	 * start of the evaluation.
	 *
	 * @param timeLimit         the time limit of the evaluation
	 * @param maxAllocatedBytes the memory that all parts of the evaluation together can allocate, in bytes
	 * @param allocatedBytes    gives the bytes that the current thread allocated, or -1
	 */
	static EvaluationGuard ofAllParts(TimeLimit timeLimit, long maxAllocatedBytes, LongSupplier allocatedBytes) {
		return ofAllParts(timeLimit, maxAllocatedBytes, maxAllocatedBytes, allocatedBytes);
	}

	/**
	 * A guard as {@link #ofAllParts(TimeLimit, long, LongSupplier)} gives it, for an evaluation that can read JSON values
	 * that other evaluations parsed.
	 *
	 * @param timeLimit          the time limit of the evaluation
	 * @param maxAllocatedBytes  the memory that the thread can allocate, in bytes
	 * @param maxBytesWithParses the memory that the thread can allocate together with the parses of these JSON values, in
	 *                           bytes. It is the limit that the evaluation has when it parses the values itself.
	 * @param allocatedBytes     gives the bytes that the current thread allocated, or -1
	 */
	static EvaluationGuard ofAllParts(TimeLimit timeLimit, long maxAllocatedBytes, long maxBytesWithParses,
			LongSupplier allocatedBytes) {
		return new EvaluationGuard(timeLimit, maxAllocatedBytes, maxBytesWithParses, allocatedBytes, true);
	}

	/**
	 * Counts the parse of a JSON value that another evaluation did, as if this evaluation did it. So the memory limit of an
	 * evaluation does not depend on the evaluations before it.
	 *
	 * @param bytes the memory of the parse, in bytes
	 * @throws PathTimeLimitException   when the time limit has ended
	 * @throws PathMemoryLimitException when the evaluation is above its limit with this parse
	 */
	void countParse(long bytes) {
		maxBytesWithParses -= bytes;
		maxAllocatedBytes = Math.min(maxAllocatedBytes, maxBytesWithParses);
		checkNow();
	}

	/** @return the bytes that the evaluation allocated until now; not correct when the JVM cannot give them */
	long allocatedBytes() {
		return allocatedBytes.getAsLong() - allocatedAtStart;
	}

	/**
	 * Starts 1 path or another part of the evaluation. When each path counts alone, it also starts the measure of the
	 * memory. When the memory of the thread cannot be measured, it logs 1 warning for the JVM, and the caller gives no
	 * result.
	 *
	 * @return {@code false} when the JVM cannot give the allocated memory of the current thread
	 */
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

	/**
	 * Ends the path. When each path counts alone, a later check does not count its bytes. Else the measure goes on, and a
	 * memory limit that has ended stays ended for the next paths too.
	 */
	void endPath() {
		if (!countsAllParts) {
			allocatedAtStart = NOT_MEASURED;
			memoryEnded = false;
		}
		comparisonEnded = false;
		intervalMask = CHECK_INTERVAL_MASK;
	}

	/**
	 * Tells at the end of an evaluation if a new start with more memory can give another answer. The answer itself does not
	 * tell it: Jayway can suppress the exception of the limit, and an operation of a request gives no result at the limit.
	 *
	 * @return {@code true} when the evaluation allocated more than its limit. Also when a check ended the evaluation because
	 *         the JVM lost the measure: a new start finds no measure from its start, so only its paths give no result.
	 *         {@code false} when this evaluation had no measure from its start, because a new start then changes nothing.
	 */
	boolean needsMoreMemory() {
		return memoryEnded
				|| allocatedAtStart >= 0 && allocatedBytes.getAsLong() - allocatedAtStart > maxAllocatedBytes;
	}

	/**
	 * Makes {@link #check()} read the clock and the memory in each call until the end of the path. The walk of a path
	 * asks for it when 1 access can allocate much memory: 256 of these accesses can use all the memory of the JVM.
	 */
	void checkEachCall() {
		intervalMask = 0;
	}

	/**
	 * Reads the clock and the memory at every 256th call only, so that a check in each access of the walk costs
	 * little. After {@link #checkEachCall()} it reads them in each call.
	 *
	 * @throws PathTimeLimitException       when the time limit has ended
	 * @throws PathMemoryLimitException     when the evaluation has allocated more than its limit
	 * @throws PathComparisonLimitException when {@link #endAtComparison()} has ended the evaluation of the path
	 */
	void check() {
		if (timeEnded || memoryEnded || comparisonEnded || (++calls & intervalMask) == 0) {
			checkNow();
		}
	}

	/**
	 * @throws PathTimeLimitException       when the time limit has ended
	 * @throws PathMemoryLimitException     when the evaluation has allocated more than its limit
	 * @throws PathComparisonLimitException when {@link #endAtComparison()} has ended the evaluation of the path
	 */
	void checkNow() {
		checkBefore(0);
	}

	/**
	 * Checks the limits before the evaluation allocates much memory in 1 step, which no check can stop.
	 *
	 * @param nextBytes the bytes that the step allocates; they count as allocated
	 * @throws PathTimeLimitException       when the time limit has ended
	 * @throws PathMemoryLimitException     when the evaluation would have allocated more than its limit
	 * @throws PathComparisonLimitException when {@link #endAtComparison()} has ended the evaluation of the path
	 */
	void checkBefore(long nextBytes) {
		if (hasStopped(nextBytes)) {
			if (comparisonEnded) {
				throw new PathComparisonLimitException();
			}
			throw timeEnded ? new PathTimeLimitException() : new PathMemoryLimitException();
		}
	}

	/**
	 * Ends the evaluation of the path before a comparison that no check can stop. Jayway can suppress the exception, so
	 * the end stays until {@link #endPath()}, and each check gives the exception again.
	 *
	 * @throws PathComparisonLimitException in each call
	 */
	void endAtComparison() {
		comparisonEnded = true;
		throw new PathComparisonLimitException();
	}

	/**
	 * Tells the same as {@link #checkBefore}, for a caller that cannot throw the exception of a limit.
	 *
	 * @param nextBytes the bytes that the next step allocates; they count as allocated
	 * @return {@code true} when a limit has ended or would end in the next step, or the thread is interrupted; it stays
	 */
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
			// A measure that is lost in the evaluation is a limit that has ended: there is no other fallback.
			memoryEnded = allocated < 0 || allocated - allocatedAtStart + nextBytes > maxAllocatedBytes;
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
					+ " of a response are not evaluated, and no error condition on a path applies. In a run, each path"
					+ " of a response gives the error of the memory limit.");
		}
	}

}
