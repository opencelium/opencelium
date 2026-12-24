package io.opencelium.execution.path;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The threads of the evaluations run the error conditions of 1 response on an executor of platform threads, with the
 * memory limit of 1 path and the time limit of the caller:
 * <ul>
 * <li>A wait in the queue counts against the time limit: when the time limit ends first, the caller gets
 * {@link PathTimeLimitException}. A path that runs past the time limit ends too, and its thread is free again.</li>
 * <li>A caller that is interrupted while it waits, or after its evaluation has ended, gets
 * {@link PathTimeLimitException}, and its interrupt flag stays set. For the value of a run, an interrupt after the
 * evaluation gives a {@link CancellationException}.</li>
 * <li>A caller whose task waits when the threads close, and a caller after the close, get
 * {@link PathTimeLimitException}.</li>
 * <li>A task that fails gives an {@link IllegalStateException} without the text of the failure and without a
 * cause.</li>
 * <li>When the memory of the thread cannot be measured, no condition with a path applies; a {@code contains} without a
 * path still applies.</li>
 * <li>A path that allocates more than 128 MB gives no result, and no condition on it applies, also not
 * {@code exists="false"}. The same is true for a filter that compares a very long number or text.</li>
 * <li>The pool has 1 thread for each processor, but at most as many as half of the heap holds at 128 MB each, and at
 * least 1.</li>
 * </ul>
 */
class EvaluationThreadsTest {

	private static final ErrorCondition ERROR_EXISTS = new ErrorCondition("body.$.error", true, null, null);

	private static final Duration BOUNDED_WAIT = Duration.ofSeconds(10);

	private static final long MB = 1024L * 1024;

	private final CountDownLatch release = new CountDownLatch(1);

	private ExecutorService executor;

	private EvaluationThreads threads;

	@AfterEach
	void releaseTheExecutor() {
		release.countDown();
		if (threads != null) {
			threads.close();
		}
	}

	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionWhenTheTimeLimitEndsWhileTheEvaluationWaitsInTheQueue() {
		threads = new EvaluationThreads(busyExecutor(), () -> 0L);
		long deadline = System.nanoTime() + Duration.ofMillis(200).toNanos();

		assertTimeoutPreemptively(BOUNDED_WAIT, () -> assertThrows(PathTimeLimitException.class,
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline)));
	}

	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionAndKeepsTheInterruptFlagWhenTheWaitingThreadIsInterrupted() {
		threads = new EvaluationThreads(busyExecutor(), () -> 0L);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		Thread.currentThread().interrupt();
		try {
			assertThrows(PathTimeLimitException.class,
					() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline));
			assertTrue(Thread.currentThread().isInterrupted());
		}
		finally {
			Thread.interrupted();
		}
	}

	/** The evaluation has ended when the interrupt comes, so the caller has nothing to wait for. */
	@Test
	void valueThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheInterruptComesAfterTheEvaluation() {
		threads = new EvaluationThreads(executorThatInterruptsItsCallerAfterTheTask(), () -> 0L);

		try {
			assertThrows(CancellationException.class, () -> threads.value(InvokerPath.parse("body.$.error"),
					lockedResponse(), new PathLimits(20, 5, 1000)));
			assertTrue(Thread.currentThread().isInterrupted());
		}
		finally {
			Thread.interrupted();
		}
	}

	/** The evaluation has ended when the interrupt comes, so the caller has nothing to wait for. */
	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionAndKeepsTheInterruptFlagWhenTheInterruptComesAfterTheEvaluation() {
		threads = new EvaluationThreads(executorThatInterruptsItsCallerAfterTheTask(), () -> 0L);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		try {
			assertThrows(PathTimeLimitException.class,
					() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline));
			assertTrue(Thread.currentThread().isInterrupted());
		}
		finally {
			Thread.interrupted();
		}
	}

	/**
	 * The path with 4 deep scans on 999 nested arrays runs for hours, and the measure gives no memory, so only the time
	 * limit can end it. Its guard ends it on the thread of the pool, and that thread then runs the next evaluation.
	 */
	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionAndFreesTheThreadWhenTheTimeLimitEndsWhileThePathRuns() {
		threads = new EvaluationThreads(singleThread(), () -> 0L);
		ReceivedResponse deepBody = new ReceivedResponse(200, Map.of("Content-Type", List.of("application/json")),
				"[".repeat(999) + "]".repeat(999));
		ErrorCondition chainedScans = new ErrorCondition("body.$..*..*..*..zz", true, null, null);
		long shortDeadline = System.nanoTime() + Duration.ofMillis(500).toNanos();

		assertTimeoutPreemptively(BOUNDED_WAIT, () -> assertThrows(PathTimeLimitException.class,
				() -> threads.errorConditionApplies(responses(chainedScans), deepBody, shortDeadline)));
		long nextDeadline = System.nanoTime() + BOUNDED_WAIT.toNanos();
		assertTimeoutPreemptively(BOUNDED_WAIT,
				() -> assertTrue(threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), nextDeadline)));
	}

	/** The failure of the measure stands for any failure of a task; its message holds a marker. */
	@Test
	void errorConditionAppliesThrowsIllegalStateExceptionWithoutTheTextOfTheFailureWhenTheTaskFails() {
		String marker = "Marker-" + UUID.randomUUID();
		LongSupplier failingMeasure = () -> {
			throw new UnsupportedOperationException(marker);
		};
		threads = new EvaluationThreads(singleThread(), failingMeasure);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline));

		assertAll(() -> assertFalse(String.valueOf(failure.getMessage()).contains(marker)),
				() -> assertNull(failure.getCause()));
	}

	@ParameterizedTest(name = "exists={0}")
	@ValueSource(booleans = {true, false})
	void errorConditionAppliesGivesFalseForAPathWhenTheMemoryOfTheThreadCannotBeMeasured(boolean exists) {
		threads = new EvaluationThreads(singleThread(), () -> -1L);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();
		ErrorCondition condition = new ErrorCondition(exists ? "body.$.error" : "body.$.missing", exists, null, null);

		assertFalse(threads.errorConditionApplies(responses(condition), lockedResponse(), deadline));
	}

	@Test
	void errorConditionAppliesGivesTrueForAContainsWithoutAPathWhenTheMemoryOfTheThreadCannotBeMeasured() {
		threads = new EvaluationThreads(singleThread(), () -> -1L);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		assertTrue(threads.errorConditionApplies(responses(new ErrorCondition(null, null, null, "locked")),
				lockedResponse(), deadline));
	}

	/** Each reading of the measure gives 200 MB more than the reading before, so each path passes its limit at once. */
	@ParameterizedTest(name = "exists={0}")
	@ValueSource(booleans = {true, false})
	void errorConditionAppliesGivesFalseWhenThePathAllocatesMoreThanItsMemoryLimit(boolean exists) {
		AtomicLong allocated = new AtomicLong();
		threads = new EvaluationThreads(singleThread(), () -> allocated.addAndGet(200 * MB));
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();
		ErrorCondition condition = new ErrorCondition(exists ? "body.$.error" : "body.$.missing", exists, null, null);

		assertFalse(threads.errorConditionApplies(responses(condition), lockedResponse(), deadline));
	}

	@Test
	void errorConditionAppliesGivesTrueWhenThePathAllocatesLessThanItsMemoryLimit() {
		threads = new EvaluationThreads(singleThread(), () -> 0L);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		assertTrue(threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline));
	}

	@ParameterizedTest(name = "{0} processors, {1} MB heap -> {2}")
	@CsvSource({"16, 2048, 8", "4, 8192, 4", "8, 100, 1", "1, 64, 1", "6, 1536, 6"})
	void poolSizeGivesTheProcessorsButAtMostHalfOfTheHeapIn128MbParts(int processors, long heapMb, int size) {
		assertEquals(size, EvaluationThreads.poolSize(processors, heapMb * MB));
	}

	/** The deadline is far away, so only the close can end the wait. */
	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionWhenTheThreadsCloseWhileTheEvaluationWaits() throws Exception {
		CountDownLatch waiting = new CountDownLatch(1);
		ExecutorService busy = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>() {

			@Override
			public boolean offer(Runnable evaluation) {
				boolean added = super.offer(evaluation);
				waiting.countDown();
				return added;
			}

		});
		busy.execute(this::waitForTheRelease);
		threads = new EvaluationThreads(busy, () -> 0L);
		long deadline = System.nanoTime() + Duration.ofHours(1).toNanos();
		FutureTask<Boolean> request = new FutureTask<>(
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline));
		Thread.ofVirtual().start(request);
		assertTrue(waiting.await(BOUNDED_WAIT.toSeconds(), TimeUnit.SECONDS), "the evaluation waits for the thread");

		threads.close();

		assertInstanceOf(PathTimeLimitException.class, assertThrows(ExecutionException.class,
				() -> request.get(BOUNDED_WAIT.toSeconds(), TimeUnit.SECONDS)).getCause());
	}

	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionWhenTheThreadsAreClosed() {
		threads = new EvaluationThreads(singleThread(), () -> 0L);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		threads.close();

		assertThrows(PathTimeLimitException.class,
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline));
	}

	/** The library needs 11 seconds to compare a text with 1,000,000 digits, and no check can stop it. */
	@ParameterizedTest(name = "exists={0}")
	@ValueSource(booleans = {true, false})
	void errorConditionAppliesGivesFalseWhenAFilterComparesATextWithAMillionDigits(boolean exists) {
		threads = new EvaluationThreads(singleThread(), () -> 0L);
		ReceivedResponse digits = new ReceivedResponse(200, Map.of("Content-Type", List.of("application/json")),
				"[[\"" + "1234567890".repeat(100_000) + "\"]]");
		ErrorCondition filter = new ErrorCondition("body.$[?(3 in @)]", exists, null, null);
		long deadline = System.nanoTime() + BOUNDED_WAIT.toNanos();

		assertTimeoutPreemptively(BOUNDED_WAIT,
				() -> assertFalse(threads.errorConditionApplies(responses(filter), digits, deadline)));
	}

	/** 1 platform thread whose only work waits until the end of the test, so each new task stays in the queue. */
	private ExecutorService busyExecutor() {
		ExecutorService busy = singleThread();
		busy.execute(this::waitForTheRelease);
		return busy;
	}

	/** 1 platform thread. The caller of {@code execute} waits for the end of its task and is interrupted then. */
	private static ExecutorService executorThatInterruptsItsCallerAfterTheTask() {
		return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {

			@Override
			public void execute(Runnable evaluation) {
				CompletableFuture.runAsync(evaluation, super::execute).join();
				Thread.currentThread().interrupt();
			}

		};
	}

	private void waitForTheRelease() {
		try {
			release.await(1, TimeUnit.MINUTES);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	private ExecutorService singleThread() {
		executor = Executors.newSingleThreadExecutor();
		return executor;
	}

	private static ReceivedResponse lockedResponse() {
		return new ReceivedResponse(200, Map.of("Content-Type", List.of("application/json")), "{\"error\": \"locked\"}");
	}

	private static List<Response> responses(ErrorCondition... conditions) {
		return List.of(new Response("200", null, null, List.of(conditions)));
	}

}
