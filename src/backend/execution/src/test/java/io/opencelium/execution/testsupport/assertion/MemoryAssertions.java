package io.opencelium.execution.testsupport.assertion;

import java.util.concurrent.TimeUnit;

import io.opencelium.execution.path.MemoryBudget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Examines the memory that the evaluations of a test have. */
public final class MemoryAssertions {

	private static final long LONGEST_WAIT_NANOS = TimeUnit.SECONDS.toNanos(10);

	private MemoryAssertions() {
	}

	/**
	 * Asserts that no evaluation and no kept body has memory of the budget, at the latest after 10 seconds. An evaluation
	 * gives its memory back on its own thread, so its caller can have the answer some time before that.
	 */
	public static void assertNoMemoryUsed(MemoryBudget budget) {
		waitUntilLessIsUsed(budget, 1);
		assertEquals(0, budget.usedBytes(), "the bytes in the budget");
	}

	/**
	 * Asserts that kept bodies have memory of the budget when no evaluation has any. The memory of an evaluation that ended
	 * can come back after its answer. So this method waits until the budget has less memory in use than an evaluation takes,
	 * for 10 seconds or less.
	 *
	 * @param atLeast  the bytes that the parses of the bodies allocated, or some less
	 * @param lessThan more than the bodies need, and less than an evaluation with much memory takes
	 */
	public static void assertOnlyBodiesUseMemory(MemoryBudget budget, long atLeast, long lessThan) {
		waitUntilLessIsUsed(budget, lessThan);
		long usedBytes = budget.usedBytes();
		assertTrue(usedBytes >= atLeast && usedBytes < lessThan, "the bytes in the budget are " + usedBytes
				+ ", and not from " + atLeast + " to " + lessThan);
	}

	private static void waitUntilLessIsUsed(MemoryBudget budget, long bytes) {
		long start = System.nanoTime();
		while (budget.usedBytes() >= bytes && System.nanoTime() - start < LONGEST_WAIT_NANOS) {
			Thread.onSpinWait();
		}
	}

}
