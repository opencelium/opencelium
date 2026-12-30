package io.opencelium.execution.path;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.PathValue.AboveLimit;
import io.opencelium.execution.path.PathValue.Found;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.testsupport.fake.ThreadMemory;
import io.opencelium.execution.testsupport.fixture.LargeValue;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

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
 * <li>The pool has 1 thread for each processor. With a heap of less than 256 MB, it has 1 thread.</li>
 * </ul>
 * All evaluations, also the ones of a run, share 1 memory budget, which is the half of the heap:
 * <ul>
 * <li>An evaluation that needs little memory does not wait for the ones that need much, also when they wait for memory
 * or when there are as many of them as threads.</li>
 * <li>An evaluation that needs much memory waits until the budget has the memory of its full limit. When the limit is
 * above the memory that 1 evaluation can have, it waits for that memory. Then it gives the same answer as without the
 * wait. In a run, the wait does not count as time, and the evaluation has its full time after it. For a request, the
 * wait counts against the deadline.</li>
 * <li>A request also waits for memory when only the parse of its body needs much memory.</li>
 * <li>The memory goes back 1 time, when the evaluation has ended on its thread, also when its caller left before
 * that.</li>
 * <li>An interrupt of the caller and the close of the threads end the wait for memory.</li>
 * <li>An evaluation whose memory cannot be measured does not wait.</li>
 * <li>When the JVM loses the measure during an evaluation, the answer is the one of an evaluation without a measure.</li>
 * </ul>
 */
class EvaluationThreadsTest {

	private static final ErrorCondition ERROR_EXISTS = new ErrorCondition("body.$.error", true, null, null);

	private static final Duration BOUNDED_WAIT = Duration.ofSeconds(10);

	private static final long MB = 1024L * 1024;

	/** The memory of all evaluations in an application with 2 GB. */
	private static final long HALF_OF_2_GB = 1024 * MB;

	/** The defaults of the 3 installation settings. In the half of 2 GB, only 1 evaluation has this memory. */
	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	private static final InvokerPath TITLE = InvokerPath.parse("body.$.title");

	private static final PathValue TEXT_OF_THE_LARGE_VALUE = new JsonText(LargeValue.JSON);

	private final CountDownLatch release = new CountDownLatch(1);

	/** The memory of each thread, in a test with a memory budget. */
	private final ThreadMemory memory = new ThreadMemory();

	/** The clock of the evaluations of a run, in a test with a memory budget. */
	private final AtomicLong now = new AtomicLong();

	/** Each large value of the test, so that no evaluation keeps its thread after the test. */
	private final List<LargeValue> largeValues = new ArrayList<>();

	private ExecutorService executor;

	private EvaluationThreads threads;

	/** Real memory of an evaluation. The field keeps the compiler from the removal of the allocation. */
	private volatile byte[] garbage;

	@AfterEach
	void releaseTheExecutor() {
		release.countDown();
		largeValues.forEach(LargeValue::letItEnd);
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

	@ParameterizedTest(name = "{0} processors, {1} MB heap")
	@CsvSource({"8, 100", "8, 255", "1, 64"})
	void poolSizeGivesOneThreadWhenTheHeapHasLessThan256Mb(int processors, long heapMb) {
		assertEquals(1, EvaluationThreads.poolSize(processors, heapMb * MB));
	}

	/** The memory budget limits the memory, so the number of threads does not. */
	@ParameterizedTest(name = "{0} processors, {1} MB heap")
	@CsvSource({"4, 8192", "6, 1536", "16, 2048", "8, 512", "8, 256"})
	void poolSizeGivesTheProcessorsWhenTheHeapHas256MbOrMore(int processors, long heapMb) {
		assertEquals(processors, EvaluationThreads.poolSize(processors, heapMb * MB));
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

	/** The small parts of the 16 threads leave the memory of the default limit free. */
	@Test
	void jsonTextGivesTheTextWhenTheEvaluationNeedsTheMemoryOfTheDefaultLimitInAnApplicationWith2Gb()
			throws Exception {
		application(16, HALF_OF_2_GB);
		LargeValue value = new LargeValue(() -> memory.allocate(990 * MB)).letItEnd();

		assertEquals(TEXT_OF_THE_LARGE_VALUE, call(() -> threads.jsonText(value, LIMITS)).answer());
	}

	/**
	 * A limit of 10,000 MB is above the memory of all evaluations. Also then, 1 large evaluation has the memory that is
	 * there for it, the next ones wait for it, and the small evaluations keep their part. There are as many large
	 * evaluations as threads, so the ones that wait have no thread.
	 */
	@ParameterizedTest(name = "a limit of {0} MB")
	@ValueSource(ints = {1000, 10_000})
	void valueGivesTheValueWhenALargeEvaluationRunsAndOtherOnesWaitForMemory(int limitMb) throws Exception {
		application(3, HALF_OF_2_GB);
		PathLimits limits = new PathLimits(20, 5, limitMb);
		largeEvaluationWithMemory(limits);
		LargeValue second = largeValue();
		LargeValue third = largeValue();
		call(() -> threads.jsonText(second, limits));
		call(() -> threads.jsonText(third, limits));
		assertFalse(second.hasMemoryWithin(100), "the second evaluation waits for the memory of the first one");
		assertFalse(third.hasMemoryWithin(100), "the third evaluation waits for the memory of the first one");

		assertEquals(new Found("Router"), call(this::smallEvaluation).answer());
	}

	/** The limits of the 2 evaluations are the full budget, so the small parts of the other threads have no memory. */
	@Test
	void jsonTextWaitsForMemoryWhenTheLimitsOfTheLargeEvaluationsLeaveNothingForTheSmallOnes() throws Exception {
		application(4, HALF_OF_2_GB);
		PathLimits halfOfTheBudget = new PathLimits(20, 5, 512);
		LargeValue first = largeEvaluationWithMemory(halfOfTheBudget);
		LargeValue second = largeValue();

		call(() -> threads.jsonText(second, halfOfTheBudget));

		assertFalse(second.hasMemoryWithin(100), "both evaluations have the full budget");
		first.letItEnd();
		assertHasMemory(second);
	}

	/** The budget has the memory of both large evaluations, so only the 2 threads are short. */
	@Test
	void valueGivesTheValueWhenThereAreAsManyLargeEvaluationsAsThreads() throws Exception {
		application(2, HALF_OF_2_GB);
		PathLimits limits = new PathLimits(20, 5, 400);
		largeEvaluationWithMemory(limits);
		LargeValue second = largeValue();
		call(() -> threads.jsonText(second, limits));
		// The second evaluation gets the time to take the last thread, if it can.
		second.hasMemoryWithin(100);

		assertEquals(new Found("Router"), call(this::smallEvaluation).answer());
	}

	/**
	 * Each read of the measure gives 30 MB more. So each operation needs more than a small part, and less than its limit.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operations")
	void operationWaitsForMemoryAndGivesItsAnswerWhenAnotherEvaluationHasTheMemory(String operation,
			Function<EvaluationThreads, Object> evaluation, Object answer) throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeEvaluationWithMemory(LIMITS);
		memory.allocateBeforeEachRead(30 * MB);

		Caller<Object> caller = call(() -> evaluation.apply(threads));
		caller.assertWaits();
		first.letItEnd();

		assertEquals(answer, caller.answer());
	}

	static Stream<Arguments> operations() {
		ReceivedResponse router = json("{\"title\":\"Router\"}");
		Map<String, String> value = Map.of("title", "Router");
		return Stream.of(operation("value", threads -> threads.value(TITLE, router, LIMITS), new Found("Router")),
				operation("valueInText",
						threads -> threads.valueInText("Router", InvokerPath.parse("body.$"), LIMITS),
						new Found("Router")),
				operation("jsonText of a path", threads -> threads.jsonText(TITLE, router, LIMITS),
						new JsonText("\"Router\"")),
				operation("jsonText of a value", threads -> threads.jsonText(value, LIMITS),
						new JsonText("{\"title\":\"Router\"}")),
				operation("jsonTextIn", threads -> threads.jsonTextIn(value, TITLE, LIMITS),
						new JsonText("\"Router\"")),
				operation("bodyText", threads -> threads.bodyText(threads.keep(router), LIMITS),
						new JsonText("{\"title\":\"Router\"}")),
				operation("values",
						threads -> threads.values(TITLE, List.of(new JsonText("{\"title\":\"Router\"}")), LIMITS),
						List.of(new Found("Router"))),
				operation("types", threads -> threads.types(List.of(TITLE), router, LIMITS),
						Optional.of(List.of(JsonType.TEXT))),
				operation("errorConditionApplies with a value",
						threads -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline()),
						true),
				operation("errorConditionApplies without a value",
						threads -> threads.errorConditionApplies(
								responses(new ErrorCondition("body.$.missing", false, null, null)), lockedResponse(),
								deadline()),
						true),
				operation("valueTexts", threads -> threads.valueTexts(List.of(TITLE), router, deadline()),
						Optional.of(Map.of(TITLE, "Router"))));
	}

	/**
	 * The parse of the body reads the measure more than 200 times, and the walk of the path 3 times. So the parse needs
	 * more than 40 MB, and the walk less than 1 MB. Many requests can parse at the same time, so the parse counts too.
	 */
	@Test
	void errorConditionAppliesWaitsForMemoryAndGivesTrueWhenOnlyTheParseOfTheBodyNeedsMuchMemory() throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeEvaluationWithMemory(LIMITS);
		memory.allocateBeforeEachRead(200_000);
		ReceivedResponse body = json("{\"error\":\"locked\",\"text\":\"" + "x".repeat(1_000_000) + "\"}");

		Caller<Boolean> request = call(
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), body, deadline()));
		request.assertWaits();
		first.letItEnd();

		assertTrue(request.answer());
	}

	/** The clock goes 1 hour forward while the second evaluation waits. */
	@Test
	void jsonTextGivesTheTextWhenTheWaitForMemoryIsLongerThanTheTimeLimit() throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeEvaluationWithMemory(LIMITS);
		LargeValue second = largeValue().letItEnd();
		Caller<PathValue> caller = call(() -> threads.jsonText(second, LIMITS));
		assertFalse(second.hasMemoryWithin(100), "the second evaluation waits for the memory of the first one");

		now.addAndGet(Duration.ofHours(1).toNanos());
		first.letItEnd();

		assertEquals(TEXT_OF_THE_LARGE_VALUE, caller.answer());
	}

	/** The evaluation needs 3 of its 5 seconds before it stops for more memory, and 3 seconds after its new start. */
	@Test
	void jsonTextGivesTheTextWhenTheTwoStartsOfTheEvaluationTogetherNeedMoreThanTheTimeLimit() throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue value = new LargeValue(() -> {
			memory.allocate(100 * MB);
			now.addAndGet(Duration.ofSeconds(3).toNanos());
		}).letItEnd();

		assertEquals(TEXT_OF_THE_LARGE_VALUE, call(() -> threads.jsonText(value, LIMITS)).answer());
	}

	/** The next evaluation gets the memory, so the request whose time ended does not take it. */
	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionWhenTheTimeLimitEndsWhileItWaitsForMemory()
			throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeEvaluationWithMemory(LIMITS);
		memory.allocateBeforeEachRead(60 * MB);
		long shortDeadline = System.nanoTime() + Duration.ofMillis(200).toNanos();

		Caller<Boolean> request = call(
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), shortDeadline));

		assertEquals(PathTimeLimitException.class, request.failure().getClass());
		memory.allocateBeforeEachRead(0);
		first.letItEnd();
		assertTheNextLargeEvaluationGivesItsText();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("exceptionsOfAStop")
	void operationThrowsItsExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedWhileItWaitsForMemory(
			String operation, Function<EvaluationThreads, Object> evaluation, Class<? extends Exception> exception)
			throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeEvaluationWithMemory(LIMITS);
		memory.allocateBeforeEachRead(60 * MB);
		Caller<Object> caller = call(() -> evaluation.apply(threads));
		caller.assertWaits();

		caller.thread().interrupt();

		assertEquals(exception, caller.failure().getClass());
		assertTrue(caller.interrupted().get(), "the interrupt flag of the thread");
		memory.allocateBeforeEachRead(0);
		first.letItEnd();
		assertTheNextLargeEvaluationGivesItsText();
	}

	/** The first evaluation keeps its memory, so only the close can end the wait. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("exceptionsOfAStop")
	void operationThrowsItsExceptionWhenTheThreadsCloseWhileItWaitsForMemory(String operation,
			Function<EvaluationThreads, Object> evaluation, Class<? extends Exception> exception) throws Exception {
		application(4, HALF_OF_2_GB);
		largeEvaluationWithMemory(LIMITS);
		memory.allocateBeforeEachRead(60 * MB);
		Caller<Object> caller = call(() -> evaluation.apply(threads));
		caller.assertWaits();

		threads.close();

		assertEquals(exception, caller.failure().getClass());
	}

	static Stream<Arguments> exceptionsOfAStop() {
		return Stream.of(
				operation("a run", threads -> threads.value(TITLE, json("{\"title\":\"Router\"}"), LIMITS),
						CancellationException.class),
				operation("a request",
						threads -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(),
								System.nanoTime() + Duration.ofHours(1).toNanos()),
						PathTimeLimitException.class));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("endsWithAnAnswer")
	void jsonTextGivesTheTextWhenTheEvaluationBeforeItEndedWithAnAnswer(String description,
			BiConsumer<ThreadMemory, AtomicLong> lastStep, PathValue answer) throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeValue(() -> lastStep.accept(memory, now)).letItEnd();

		assertEquals(answer, call(() -> threads.jsonText(first, LIMITS)).answer());

		assertTheNextLargeEvaluationGivesItsText();
	}

	static Stream<Arguments> endsWithAnAnswer() {
		return Stream.of(end("the text", (memory, now) -> {
		}, TEXT_OF_THE_LARGE_VALUE),
				end("the memory limit", (memory, now) -> memory.allocate(1000 * MB),
						new AboveLimit(ExceededLimit.MEMORY)),
				end("the time limit", (memory, now) -> now.addAndGet(Duration.ofSeconds(6).toNanos()),
						new AboveLimit(ExceededLimit.TIME)));
	}

	@Test
	void jsonTextGivesTheTextWhenTheEvaluationBeforeItFailedWithAnException() throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeValue(() -> {
			throw new IllegalArgumentException();
		}).letItEnd();

		assertEquals(IllegalStateException.class, call(() -> threads.jsonText(first, LIMITS)).failure().getClass());

		assertTheNextLargeEvaluationGivesItsText();
	}

	@Test
	void jsonTextGivesTheTextWhenTheEvaluationBeforeItFailedWithAnError() throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeValue(() -> {
			throw new OutOfMemoryError();
		}).letItEnd();

		assertEquals(OutOfMemoryError.class, call(() -> threads.jsonText(first, LIMITS)).failure().getClass());

		assertTheNextLargeEvaluationGivesItsText();
	}

	/** The third evaluation waits for the second one, so the memory of the first one came back only 1 time. */
	@Test
	void jsonTextWaitsForTheEndOfTheEvaluationWhenItsCancelledCallerLeftBefore() throws Exception {
		application(4, HALF_OF_2_GB);
		LargeValue first = largeValue();
		Caller<PathValue> cancelled = call(() -> threads.jsonText(first, LIMITS));
		assertHasMemory(first);
		cancelled.thread().interrupt();
		assertEquals(CancellationException.class, cancelled.failure().getClass());

		LargeValue second = largeValue();
		call(() -> threads.jsonText(second, LIMITS));
		assertFalse(second.hasMemoryWithin(100), "the first evaluation is still on its thread");
		first.letItEnd();
		assertHasMemory(second);

		LargeValue third = largeValue();
		call(() -> threads.jsonText(third, LIMITS));
		assertFalse(third.hasMemoryWithin(100), "the second evaluation has the memory");
		second.letItEnd();
		assertHasMemory(third);
	}

	/**
	 * The only thread is busy when the evaluation comes to it with its memory, so its caller leaves before the second
	 * start. The pool can remove an evaluation from its queue, and another executor cannot: its thread then takes the
	 * cancelled evaluation.
	 */
	@ParameterizedTest(name = "the executor can remove the evaluation: {0}")
	@ValueSource(booleans = {true, false})
	void jsonTextGivesTheTextWhenTheCallerBeforeItLeftWhileItsEvaluationWaitedForAThreadWithItsMemory(
			boolean canRemove) throws Exception {
		CountDownLatch secondStartWaits = new CountDownLatch(1);
		AtomicInteger starts = new AtomicInteger();
		ExecutorService pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {

			@Override
			public void execute(Runnable evaluation) {
				boolean second = starts.incrementAndGet() == 2;
				if (second) {
					super.execute(EvaluationThreadsTest.this::waitForTheRelease);
				}
				super.execute(evaluation);
				if (second) {
					secondStartWaits.countDown();
				}
			}

		};
		threads = new EvaluationThreads(canRemove ? pool : Executors.unconfigurableExecutorService(pool), memory, now::get,
				new MemoryBudget(HALF_OF_2_GB));
		LargeValue value = largeValue();
		Caller<PathValue> cancelled = call(() -> threads.jsonText(value, LIMITS));
		assertTrue(secondStartWaits.await(BOUNDED_WAIT.toSeconds(), TimeUnit.SECONDS), "the evaluation has its memory");

		cancelled.thread().interrupt();

		assertEquals(CancellationException.class, cancelled.failure().getClass());
		release.countDown();
		assertTheNextLargeEvaluationGivesItsText();
		assertFalse(value.hasMemoryWithin(0), "the cancelled evaluation never runs");
	}

	/** The executor throws at the second start of an evaluation, when the evaluation has its memory. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failuresOfTheExecutor")
	void jsonTextGivesTheTextWhenTheExecutorRefusesTheEvaluationBeforeItWithItsMemory(String description,
			Runnable failure, Class<? extends Throwable> exception) throws Exception {
		AtomicInteger starts = new AtomicInteger();
		ExecutorService pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {

			@Override
			public void execute(Runnable evaluation) {
				if (starts.incrementAndGet() == 2) {
					failure.run();
				}
				super.execute(evaluation);
			}

		};
		threads = new EvaluationThreads(pool, memory, now::get, new MemoryBudget(HALF_OF_2_GB));
		LargeValue value = largeValue();

		assertEquals(exception, call(() -> threads.jsonText(value, LIMITS)).failure().getClass());

		assertTheNextLargeEvaluationGivesItsText();
		assertFalse(value.hasMemoryWithin(0), "the evaluation without a thread never runs");
	}

	static Stream<Arguments> failuresOfTheExecutor() {
		return Stream.of(failure("the system has no memory for a thread", () -> {
			throw new OutOfMemoryError();
		}, OutOfMemoryError.class), failure("the executor refuses the evaluation", () -> {
			throw new RejectedExecutionException();
		}, CancellationException.class), failure("the executor fails with another exception", () -> {
			throw new IllegalThreadStateException();
		}, IllegalThreadStateException.class));
	}

	/**
	 * Each read of the measure gives 60 MB more, so the evaluation of the request stops and starts again with the memory.
	 * Its second start is busy when its caller leaves. The run needs the memory of the request too.
	 */
	@Test
	void jsonTextWaitsForTheEndOfTheEvaluationOfARequestWhenTheTimeOfTheRequestEndedBefore() throws Exception {
		CountDownLatch busy = new CountDownLatch(1);
		AtomicInteger starts = new AtomicInteger();
		threads = new EvaluationThreads(platformThreads(4, starts::incrementAndGet), () -> {
			if (starts.get() == 2) {
				busy.countDown();
				calculateUntilTheRelease();
			}
			return memory.getAsLong();
		}, now::get, new MemoryBudget(HALF_OF_2_GB));
		memory.allocateBeforeEachRead(60 * MB);
		// The second start must come in this time also on a busy computer.
		long shortDeadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
		Caller<Boolean> request = call(
				() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), shortDeadline));
		assertEquals(PathTimeLimitException.class, request.failure().getClass());
		assertEquals(0, busy.getCount(), "the evaluation of the request has its memory");
		memory.allocateBeforeEachRead(0);

		LargeValue value = largeValue();
		call(() -> threads.jsonText(value, LIMITS));
		assertFalse(value.hasMemoryWithin(100), "the evaluation of the request is still on its thread");
		release.countDown();

		assertHasMemory(value);
	}

	/** The JVM loses the measure while the first evaluation has the memory. */
	@Test
	void operationGivesItsAnswerWithoutAWaitWhenTheMemoryCannotBeMeasuredAndAnotherEvaluationHasTheMemory()
			throws Exception {
		application(4, HALF_OF_2_GB);
		largeEvaluationWithMemory(LIMITS);

		memory.switchOff();

		assertEquals(new AboveLimit(ExceededLimit.MEMORY), call(this::smallEvaluation).answer());
		assertFalse(call(() -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline()))
			.answer());
	}

	/** A management tool can switch the measure off at each time, so also between 2 checks of the evaluation. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("operationsThatLoseTheMeasure")
	void operationGivesItsAnswerWithoutAMeasureWhenTheJvmLosesTheMeasureDuringTheEvaluation(String operation,
			Function<EvaluationThreads, Object> evaluation, Object answer) throws Exception {
		assertEquals(Set.of(answer), answersWhenTheJvmLosesTheMeasureAtEachRead(evaluation));
	}

	static Stream<Arguments> operationsThatLoseTheMeasure() {
		ErrorCondition missing = new ErrorCondition("body.$.missing", true, null, null);
		ErrorCondition contains = new ErrorCondition(null, null, null, "locked");
		return Stream.of(
				operation("a condition with a path",
						threads -> threads.errorConditionApplies(responses(ERROR_EXISTS), lockedResponse(), deadline()),
						false),
				operation("a contains without a path after a condition with a path",
						threads -> threads.errorConditionApplies(responses(missing, contains), lockedResponse(),
								deadline()),
						true),
				operation("a value of a run", threads -> threads.value(TITLE, json("{\"title\":\"Router\"}"), LIMITS),
						new AboveLimit(ExceededLimit.MEMORY)));
	}

	/**
	 * An application with less than 256 MB has less than 128 MB for all evaluations. The limit of a request stays. In the
	 * third request, the walk of the path allocates 120 MB in each start of the evaluation. The 2 requests before it are
	 * the same with less memory, and they tell the measure where the walk is.
	 */
	@ParameterizedTest(name = "a budget of {0} MB")
	@ValueSource(longs = {50, 100, 128})
	void errorConditionAppliesGivesTrueWhenThePathNeeds120MbInASmallApplication(long budgetMb) throws Exception {
		MemoryOfTheWalk walk = new MemoryOfTheWalk(120 * MB);
		threads = new EvaluationThreads(platformThreads(1, walk::nextStart), walk, now::get,
				new MemoryBudget(budgetMb * MB));
		ErrorCondition longWalk = new ErrorCondition("body.$.items[?(@.id == 1)]", true, null, null);
		ReceivedResponse items = ResponseFixture.jsonOfItems(20_000);

		for (int request = 1; request <= 3; request++) {
			walk.nextRequest();
			assertTrue(call(() -> threads.errorConditionApplies(responses(longWalk), items, deadline())).answer(),
					"request " + request);
		}
		assertEquals(120 * MB, walk.allocatedInTheLastStart());
	}

	/**
	 * The real threads and the real memory. The heap of the tests has 512 MB, so the default limit of 1000 MB is above
	 * its half.
	 */
	@Test
	void jsonTextGivesTheMemoryLimitOnlyWhenTheValueNeedsMoreThanHalfOfTheHeapOfTheApplication() throws Exception {
		threads = new EvaluationThreads();
		long halfOfTheHeapMb = Runtime.getRuntime().maxMemory() / MB / 2;
		LargeValue below = valueWithRealMemory(100);
		LargeValue above = valueWithRealMemory(halfOfTheHeapMb + 1);

		assertAll(() -> assertEquals(TEXT_OF_THE_LARGE_VALUE, call(() -> threads.jsonText(below, LIMITS)).answer()),
				() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY),
						call(() -> threads.jsonText(above, LIMITS)).answer()));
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

	/** @return platform threads that do this before each start of an evaluation, also before its start with more memory */
	private static ExecutorService platformThreads(int count, Runnable beforeEachStart) {
		return new ThreadPoolExecutor(count, count, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {

			@Override
			protected void beforeExecute(Thread thread, Runnable evaluation) {
				beforeEachStart.run();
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

	/** Keeps the thread busy until the release. An interrupt does not stop it, as in a long calculation. */
	private void calculateUntilTheRelease() {
		while (release.getCount() > 0) {
			Thread.onSpinWait();
		}
	}

	/** The evaluations with this number of threads and this memory for all of them; the test controls the clock. */
	private void application(int threadCount, long budgetBytes) {
		threads = new EvaluationThreads(Executors.newFixedThreadPool(threadCount), memory, now::get,
				new MemoryBudget(budgetBytes));
	}

	/**
	 * Does the evaluation again for each read of the measure, and the JVM loses the measure at that read. The first read
	 * is the start of the evaluation, and the last one comes after its end.
	 */
	private Set<Object> answersWhenTheJvmLosesTheMeasureAtEachRead(Function<EvaluationThreads, Object> evaluation)
			throws Exception {
		AtomicInteger reads = new AtomicInteger();
		AtomicInteger lostAt = new AtomicInteger(Integer.MAX_VALUE);
		threads = new EvaluationThreads(singleThread(), () -> reads.incrementAndGet() < lostAt.get() ? 0 : -1);
		call(() -> evaluation.apply(threads)).answer();
		int lastRead = reads.get();
		Set<Object> answers = new HashSet<>();
		for (int read = 2; read < lastRead; read++) {
			reads.set(0);
			lostAt.set(read);
			answers.add(call(() -> evaluation.apply(threads)).answer());
		}
		return answers;
	}

	private LargeValue largeValue() {
		return largeValue(() -> {
		});
	}

	/** @return a value whose evaluation needs 100 MB, and does this last step */
	private LargeValue largeValue(Runnable lastStep) {
		LargeValue value = new LargeValue(() -> memory.allocate(100 * MB), lastStep);
		largeValues.add(value);
		return value;
	}

	/** @return a value whose evaluation allocates real memory, which nothing keeps */
	private LargeValue valueWithRealMemory(long megabytes) {
		return new LargeValue(() -> {
			for (long i = 0; i < megabytes; i++) {
				garbage = new byte[(int) MB];
			}
		}).letItEnd();
	}

	/** @return the value of an evaluation that has the memory of its full limit until the test lets it end */
	private LargeValue largeEvaluationWithMemory(PathLimits limits) throws InterruptedException {
		LargeValue value = largeValue();
		call(() -> threads.jsonText(value, limits));
		assertHasMemory(value);
		return value;
	}

	private static void assertHasMemory(LargeValue value) throws InterruptedException {
		assertTrue(value.hasMemoryWithin(BOUNDED_WAIT.toMillis()), "the evaluation has the memory of its full limit");
	}

	/** The next evaluation needs the memory of the evaluations before it. */
	private void assertTheNextLargeEvaluationGivesItsText() throws Exception {
		LargeValue next = largeValue().letItEnd();

		assertEquals(TEXT_OF_THE_LARGE_VALUE, call(() -> threads.jsonText(next, LIMITS)).answer());
	}

	private PathValue smallEvaluation() {
		return threads.value(TITLE, json("{\"title\": \"Router\"}"), LIMITS);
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

	private static long deadline() {
		return System.nanoTime() + BOUNDED_WAIT.toNanos();
	}

	private static Arguments operation(String name, Function<EvaluationThreads, Object> evaluation, Object result) {
		return arguments(name, evaluation, result);
	}

	private static Arguments end(String description, BiConsumer<ThreadMemory, AtomicLong> lastStep, PathValue answer) {
		return arguments(description, lastStep, answer);
	}

	private static Arguments failure(String description, Runnable failure, Class<? extends Throwable> exception) {
		return arguments(description, failure, exception);
	}

	/** Calls an operation on a virtual thread, as a node does. */
	private static <T> Caller<T> call(Callable<T> operation) {
		AtomicBoolean interrupted = new AtomicBoolean();
		FutureTask<T> call = new FutureTask<>(() -> {
			try {
				return operation.call();
			}
			finally {
				interrupted.set(Thread.currentThread().isInterrupted());
			}
		});
		return new Caller<>(Thread.ofVirtual().start(call), call, interrupted);
	}

	/**
	 * A memory measure for 1 thread, with this memory in the walk of the path. The walk is the last part of an evaluation
	 * and reads the measure much more than 5 times, so the 5th read before the end is in the walk. It does not matter if
	 * the parse of the body before it reads the measure too.
	 * <p>
	 * The number of the reads can be different in the first and in the second start of an evaluation. So each of them
	 * first comes to its end without the memory, in 1 request, and has the memory from the next request on.
	 */
	private static final class MemoryOfTheWalk implements LongSupplier {

		private static final int DISTANCE = 5;

		private final long bytes;

		/** The read with the memory, for each start of an evaluation that came to its end. */
		private final Map<Integer, Integer> readInTheWalk = new HashMap<>();

		private int start;

		private int reads;

		private long allocated;

		private MemoryOfTheWalk(long bytes) {
			this.bytes = bytes;
		}

		/** To be called before each request, after the end of the request before it. */
		void nextRequest() {
			if (start > 0) {
				readInTheWalk.putIfAbsent(start, reads - DISTANCE);
			}
			start = 0;
		}

		void nextStart() {
			start++;
			reads = 0;
			allocated = 0;
		}

		long allocatedInTheLastStart() {
			return allocated;
		}

		@Override
		public long getAsLong() {
			reads++;
			if (reads == readInTheWalk.getOrDefault(start, 0)) {
				allocated += bytes;
			}
			return allocated;
		}

	}

	/**
	 * A thread that calls an operation.
	 *
	 * @param interrupted the interrupt flag of the thread at the end of the call
	 */
	private record Caller<T>(Thread thread, FutureTask<T> call, AtomicBoolean interrupted) {

		T answer() throws Exception {
			return call.get(BOUNDED_WAIT.toSeconds(), TimeUnit.SECONDS);
		}

		Throwable failure() {
			return assertThrows(ExecutionException.class, this::answer).getCause();
		}

		/** An operation that does not wait ends in this time. */
		void assertWaits() {
			assertThrows(TimeoutException.class, () -> call.get(100, TimeUnit.MILLISECONDS), "the caller waits");
		}

	}

}
