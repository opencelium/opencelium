package io.opencelium.execution.testsupport.assertion;

import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.sun.management.ThreadMXBean;

import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Examines the memory that the evaluations of a test have, the memory that a value or a call needs in the heap, and the
 * memory that a work takes for its objects.
 */
public final class MemoryAssertions {

	private static final long LONGEST_WAIT_NANOS = TimeUnit.SECONDS.toNanos(10);

	/** The time between 2 measurements of a call. The call does its work in this time, because a measurement stops it. */
	private static final Duration TIME_TO_WORK = Duration.ofMillis(50);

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

	/**
	 * Asserts that a value keeps less than this memory in the heap. The objects from before the call do not count.
	 *
	 * @param bytes much more than the value needs, because the other objects of the JVM change the measurement too
	 * @param value makes the value, whose garbage does not count either
	 */
	public static void assertKeepsLessThan(long bytes, Supplier<?> value) {
		long before = usedHeap();
		Object kept = value.get();
		long used = usedHeap() - before;
		Reference.reachabilityFence(kept);
		assertTrue(used < bytes, "the value keeps " + used + " bytes, and not less than " + bytes);
	}

	/**
	 * Asserts the memory that a call has in the heap at its peak. This includes the values that the call gets, when the
	 * supplier makes them. The objects from before the supplier and the garbage do not count. The call must hold its peak for
	 * some seconds, because the method measures the heap again and again until the end of the call.
	 *
	 * @param atLeast  some less than the call needs, so that the test shows that the call really had its memory
	 * @param lessThan some more than the call can have, because the other objects of the JVM change the measurement too
	 * @param start    makes the values of the call and starts it
	 * @return the result of the call
	 */
	public static <T> T assertHasAtItsPeak(long atLeast, long lessThan, Supplier<RunningCall<T>> start) throws Exception {
		long before = usedHeap();
		RunningCall<T> call = start.get();
		long peak = 0;
		while (!call.endsIn(TIME_TO_WORK)) {
			peak = Math.max(peak, usedHeap() - before);
		}
		T result = call.result();
		assertTrue(peak >= atLeast && peak < lessThan,
				"the call has " + peak + " bytes at its peak, and not from " + atLeast + " to " + lessThan);
		return result;
	}

	/**
	 * Asserts that a work on the current thread makes objects of less than this size. So it shows that the work does not go
	 * through a large list again and again and makes objects for it. The number does not depend on the speed of the computer.
	 *
	 * @param bytes more than the work needs
	 */
	public static void assertAllocatesLessThan(long bytes, Runnable work) {
		ThreadMXBean jvm = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		long before = jvm.getCurrentThreadAllocatedBytes();
		work.run();
		long allocated = jvm.getCurrentThreadAllocatedBytes() - before;
		assertTrue(allocated < bytes, "the work allocates " + allocated + " bytes, and not less than " + bytes);
	}

	/** @return the bytes of the objects in the heap after a full garbage collection */
	private static long usedHeap() {
		System.gc();
		return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
	}

	private static void waitUntilLessIsUsed(MemoryBudget budget, long bytes) {
		long start = System.nanoTime();
		while (budget.usedBytes() >= bytes && System.nanoTime() - start < LONGEST_WAIT_NANOS) {
			Thread.onSpinWait();
		}
	}

}
