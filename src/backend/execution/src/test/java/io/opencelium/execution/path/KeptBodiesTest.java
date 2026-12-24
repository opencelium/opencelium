package io.opencelium.execution.path;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.PathValue.AboveLimit;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.PathValue.NoPlace;
import io.opencelium.execution.path.PathValue.NoResult;
import io.opencelium.execution.path.PathValue.NotReadable;
import io.opencelium.execution.testsupport.fake.ThreadMemory;
import io.opencelium.execution.testsupport.fixture.LargeValue;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertNoMemoryUsed;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertOnlyBodiesUseMemory;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * More than 1 path reads a kept body:
 * <ul>
 * <li>All paths need 1 parse while the budget has space, also when they come at the same time. Each path gets the answer
 * that it gets without the paths before it, also a reason and a limit.</li>
 * <li>The JSON value of the body has the memory of its parse in the budget until the body is closed. The close comes 1
 * time or 2 times, and also after the threads closed. When a cancelled path still reads the value, the memory comes back at
 * the end of that path.</li>
 * <li>An evaluation that waits for memory frees the JSON value of a body that no path reads. It waits while a path reads
 * the value. The next path parses the body again and gets its answer.</li>
 * <li>A path that needs more memory waits for it like each other evaluation, and it holds no body during the wait. So 2
 * such paths never wait for each other.</li>
 * <li>A path that fails, is above a limit or is cancelled leaves no memory in use.</li>
 * </ul>
 * The memory measure of a test gives the same bytes for each read. The parse of the body {@link #BODY} reads it
 * approximately 260 times and a path to 1 place less than 10 times, so the reads tell a parse from a walk.
 */
@Timeout(60)
class KeptBodiesTest {

	private static final long MB = 1024L * 1024;

	/** The memory of all evaluations in an application with 2 GB. */
	private static final long HALF_OF_2_GB = 1024 * MB;

	/** Only 1 evaluation with the default limit has space here, and no kept body beside it. */
	private static final long SPACE_FOR_1_EVALUATION = 200 * MB;

	/** The defaults of the 3 installation settings. */
	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	/** In an application with 2 GB, 3 evaluations with this limit have space at the same time, also beside 2 bodies. */
	private static final PathLimits LIMITS_WITH_SPACE = new PathLimits(20, 5, 200);

	/** With this memory for each read, a parse needs 25 MB, and a path to 1 place less than 1 MB. */
	private static final long BYTES_OF_A_READ = 100_000;

	/** The parse of {@link #BODY} reads the measure more than 250 times. */
	private static final long BYTES_OF_THE_PARSE = 25_000_000;

	/** 1 MB of text: 1,000 objects with the {@code id} 0 to 999. */
	private static final ReceivedResponse BODY = ResponseFixture.jsonOfNumberedItems(0, 1_000, 1_000);

	/** The same with the {@code id} 5000 to 5999. */
	private static final ReceivedResponse OTHER_BODY = ResponseFixture.jsonOfNumberedItems(5_000, 1_000, 1_000);

	/**
	 * 300 kB of text: 10,000 objects. The parse reads the measure more than 80 times, and the walk of {@link #EACH_ID}
	 * more than 350 times.
	 */
	private static final ReceivedResponse LONG_LIST = ResponseFixture.jsonOfNumberedItems(0, 10_000, 10);

	private static final InvokerPath EACH_ID = InvokerPath.parse("body.$.items[*].id");

	private final ThreadMemory memory = new ThreadMemory();

	/** 1 virtual thread for each caller, as the nodes of a run have them. */
	private final ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor();

	/** Lets an evaluation go on that the test stopped. */
	private final CountDownLatch release = new CountDownLatch(1);

	private MemoryBudget budget;

	private EvaluationThreads threads;

	@AfterEach
	void stopTheEvaluations() {
		release.countDown();
		threads.close();
		callers.shutdownNow();
	}

	@Test
	void jsonTextParsesTheBodyOnceWhenManyPathsReadIt() {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);
		long before = memory.reads();
		assertEquals(new JsonText("0"), idAt(body, 0));
		long readsOfTheFirstPath = memory.reads() - before;

		for (int place = 1; place <= 20; place++) {
			assertEquals(new JsonText(Integer.toString(place)), idAt(body, place));
		}
		assertEquals(new JsonText("[0,1,2]"), threads.jsonText(InvokerPath.parse("body.$.items[0:3].id"), body, LIMITS));

		long readsOfTheNextPaths = memory.reads() - before - readsOfTheFirstPath;
		assertTrue(readsOfTheNextPaths < readsOfTheFirstPath, "21 paths read the measure " + readsOfTheNextPaths
				+ " times, and the path with the parse " + readsOfTheFirstPath + " times");
	}

	/** The first path parses the body, and the second one reads the kept JSON value. Each evaluation needs much memory. */
	@ParameterizedTest(name = "{0} gives {2}")
	@MethodSource("answers")
	void jsonTextGivesTheAnswerOfASingleReadWhenThePathComesFirstAndAgain(String path, ReceivedResponse response,
			PathValue expected) {
		application(HALF_OF_2_GB);
		memory.allocateBeforeEachRead(MB);
		KeptBody body = threads.keep(response);

		PathValue first = threads.jsonText(InvokerPath.parse(path), body, new PathLimits(1, 5, 1000));
		PathValue again = threads.jsonText(InvokerPath.parse(path), body, new PathLimits(1, 5, 1000));

		assertEquals(List.of(expected, expected), List.of(first, again));
	}

	static Stream<Arguments> answers() {
		ReceivedResponse router = json("""
				{"title": "Router", "price": 1.10, "serial": 12345678901234567890123, "room": null, "ports": []}""");
		ReceivedResponse text = ResponseFixture.ofType("application/xml", "<ci/>");
		return Stream.of(arguments("body.$.price", router, new JsonText("1.10")),
				arguments("body.$.serial", router, new JsonText("12345678901234567890123")),
				arguments("body.$.room", router, new JsonText("null")),
				arguments("body.$.ports[*].id", router, new JsonText("[]")),
				arguments("body.$", json("{\"id\": 4711}"), new JsonText("{\"id\":4711}")),
				arguments("body.$", json("null"), new JsonText("null")),
				arguments("body.$.id", router, new NoPlace()), arguments("body.$.ports.length()", router, new NoResult()),
				arguments("body.$", text, new JsonText("\"<ci/>\"")), arguments("body.$.id", text, new NotReadable()),
				arguments("body.$.id", ResponseFixture.jsonOfBytes((int) MB + 1),
						new AboveLimit(ExceededLimit.RESPONSE_SIZE)),
				arguments("body.$.id", ResponseFixture.jsonOfLevels(1001), new AboveLimit(ExceededLimit.LEVELS)));
	}

	/**
	 * The limit is 30 MB. The parse needs 25 MB, and the walk of the second path alone needs 12 MB: it reads the measure 40
	 * times with 300,000 bytes each time. Without the path before it, the second path is above the limit, so it is above the
	 * limit here too. The same path in a limit of 60 MB shows that its walk alone is below 30 MB.
	 */
	@Test
	void jsonTextNamesTheMemoryLimitWhenOnlyTheParseAndTheWalkTogetherAreAboveIt() {
		application(HALF_OF_2_GB);
		PathLimits limits = new PathLimits(20, 5, 30);
		KeptBody body = threads.keep(BODY);
		assertEquals(new JsonText("0"), idAt(body, 0, limits));
		long bytesOfARead = 300_000;
		memory.allocateBeforeEachRead(bytesOfARead);

		assertEquals(new AboveLimit(ExceededLimit.MEMORY), threads.jsonText(EACH_ID, body, limits));

		long before = memory.reads();
		assertEquals(new JsonText(numbers(0, 1_000)), threads.jsonText(EACH_ID, body, new PathLimits(20, 5, 60)));
		long bytesOfTheWalk = (memory.reads() - before) * bytesOfARead;
		assertTrue(bytesOfTheWalk < 30 * MB, "the walk alone needs " + bytesOfTheWalk + " bytes");
	}

	/** The evaluation takes the 1,000 MB of its limit, and the body keeps only the memory of the parse. */
	@Test
	void usedBytesHasTheMemoryOfTheParseOnlyUntilTheCloseWhenAPathReadTheBody() {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);
		idAt(body, 0);
		assertOnlyBodiesUseMemory(budget, BYTES_OF_THE_PARSE, 2 * BYTES_OF_THE_PARSE);

		body.close();
		assertNoMemoryUsed(budget);

		body.close();
		assertNoMemoryUsed(budget);
	}

	@Test
	void closeFreesOnlyTheMemoryOfItsOwnBodyWhenAnotherBodyIsKept() {
		application(HALF_OF_2_GB);
		KeptBody closed = threads.keep(BODY);
		KeptBody open = threads.keep(OTHER_BODY);
		idAt(closed, 0, LIMITS_WITH_SPACE);
		long before = memory.reads();
		idAt(open, 0, LIMITS_WITH_SPACE);
		long readsWithAParse = memory.reads() - before;

		closed.close();

		assertOnlyBodiesUseMemory(budget, BYTES_OF_THE_PARSE, 2 * BYTES_OF_THE_PARSE);
		assertEquals(new JsonText("5001"), idAt(open, 1, LIMITS_WITH_SPACE));
		assertTrue(memory.reads() - before - readsWithAParse < readsWithAParse / 2, "the other body has no new parse");
		open.close();
		assertNoMemoryUsed(budget);
	}

	@Test
	void closeFreesTheMemoryWhenTheThreadsClosedBeforeIt() {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);
		idAt(body, 0);

		threads.close();
		body.close();

		assertNoMemoryUsed(budget);
	}

	/** The evaluation needs the full budget, so it waits until the JSON value of the body is no longer there. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("evaluationsWithTheFullBudget")
	void evaluationGivesItsAnswerWhenABodyThatNoPathReadsHasTheMemory(String evaluation,
			Function<KeptBodiesTest, Object> operation, Object answer) throws Exception {
		application(SPACE_FOR_1_EVALUATION);
		KeptBody body = threads.keep(BODY);
		idAt(body, 0);
		assertOnlyBodiesUseMemory(budget, BYTES_OF_THE_PARSE, 2 * BYTES_OF_THE_PARSE);

		Future<Object> other = callers.submit(() -> operation.apply(this));

		assertEquals(answer, other.get(10, TimeUnit.SECONDS));
		memory.allocateBeforeEachRead(BYTES_OF_A_READ);
		assertEquals(new JsonText("1"), idAt(body, 1));
		body.close();
		assertNoMemoryUsed(budget);
	}

	static Stream<Arguments> evaluationsWithTheFullBudget() {
		return Stream.of(evaluation("a run", test -> test.threads.jsonText(test.largeValue().letItEnd(), LIMITS),
				new JsonText(LargeValue.JSON)), evaluation("a request", KeptBodiesTest::errorConditionApplies, true));
	}

	private static Arguments evaluation(String name, Function<KeptBodiesTest, Object> operation, Object answer) {
		return arguments(name, operation, answer);
	}

	/** The path is in its walk at the 20th read. */
	@Test
	void evaluationWaitsForMemoryWhenAPathStillReadsTheBody() throws Exception {
		application(SPACE_FOR_1_EVALUATION);
		KeptBody body = threads.keep(LONG_LIST);
		assertEquals(new JsonText("0"), idAt(body, 0));
		memory.allocateBeforeEachRead(0);
		CountDownLatch inTheWalk = memory.stopAtRead(20, release);
		Future<PathValue> walk = callers.submit(() -> threads.jsonText(EACH_ID, body, LIMITS));
		assertTrue(inTheWalk.await(10, TimeUnit.SECONDS), "the path reads the body");
		LargeValue value = largeValue().letItEnd();

		Future<PathValue> other = callers.submit(() -> threads.jsonText(value, LIMITS));

		assertFalse(value.hasMemoryWithin(100), "the other evaluation waits for the end of the path");
		release.countDown();
		assertEquals(new JsonText(numbers(0, 10_000)), walk.get(10, TimeUnit.SECONDS));
		assertEquals(new JsonText(LargeValue.JSON), other.get(10, TimeUnit.SECONDS));
	}

	@Test
	void jsonTextNeedsNoNewParseWhenAnotherEvaluationHadSpaceBesideTheBody() {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);
		long before = memory.reads();
		idAt(body, 0);
		long readsWithAParse = memory.reads() - before;
		assertEquals(new JsonText(LargeValue.JSON),
				threads.jsonText(largeValue().letItEnd(), new PathLimits(20, 5, 300)));

		before = memory.reads();
		assertEquals(new JsonText("1"), idAt(body, 1));

		assertTrue(memory.reads() - before < readsWithAParse / 2, "the body stayed in the budget");
	}

	/** Each parse needs the full budget, so the 2 bodies are never in it together. */
	@Test
	void jsonTextGivesEachValueWhenTheBudgetHasNoSpaceForTwoBodies() {
		application(SPACE_FOR_1_EVALUATION);
		KeptBody first = threads.keep(BODY);
		KeptBody second = threads.keep(OTHER_BODY);

		for (int place = 0; place < 3; place++) {
			assertEquals(new JsonText(Integer.toString(place)), idAt(first, place));
			assertEquals(new JsonText(Integer.toString(5_000 + place)), idAt(second, place));
		}

		first.close();
		second.close();
		assertNoMemoryUsed(budget);
	}

	/** The walk needs more than the small part of an evaluation, and the memory of its limit is the full budget. */
	@Test
	void jsonTextGivesTheValueWhenThePathNeedsTheFullBudgetAndItsOwnBodyIsInIt() throws Exception {
		application(SPACE_FOR_1_EVALUATION);
		KeptBody body = threads.keep(BODY);
		idAt(body, 0);
		memory.allocateBeforeEachRead(3 * BYTES_OF_A_READ);

		Future<PathValue> walk = callers.submit(() -> threads.jsonText(EACH_ID, body, LIMITS));

		assertEquals(new JsonText(numbers(0, 1_000)), walk.get(10, TimeUnit.SECONDS));
		body.close();
		assertNoMemoryUsed(budget);
	}

	/** The budget has space for the 2 bodies, but not for the limit of 160 MB of a path beside them. */
	@Test
	void jsonTextGivesTheValuesWhenTwoPathsWaitForMemoryAndTheBodyOfEachIsInTheBudget() throws Exception {
		application(SPACE_FOR_1_EVALUATION);
		PathLimits limits = new PathLimits(20, 5, 160);
		KeptBody first = threads.keep(BODY);
		KeptBody second = threads.keep(OTHER_BODY);
		idAt(first, 0, limits);
		idAt(second, 0, limits);
		memory.allocateBeforeEachRead(3 * BYTES_OF_A_READ);

		Future<PathValue> walkOfTheFirst = callers.submit(() -> threads.jsonText(EACH_ID, first, limits));
		Future<PathValue> walkOfTheSecond = callers.submit(() -> threads.jsonText(EACH_ID, second, limits));

		assertEquals(new JsonText(numbers(0, 1_000)), walkOfTheFirst.get(10, TimeUnit.SECONDS));
		assertEquals(new JsonText(numbers(5_000, 6_000)), walkOfTheSecond.get(10, TimeUnit.SECONDS));
		first.close();
		second.close();
		assertNoMemoryUsed(budget);
	}

	/**
	 * The other body shows how often 1 path with a parse reads the measure. The budget has space for a parse of each path at
	 * the same time, so no path waits for memory.
	 */
	@Test
	void jsonTextParsesTheBodyOnceWhenPathsReadItAtTheSameTime() throws Exception {
		application(HALF_OF_2_GB);
		long before = memory.reads();
		idAt(threads.keep(OTHER_BODY), 0, LIMITS_WITH_SPACE);
		long readsWithAParse = memory.reads() - before;
		KeptBody body = threads.keep(BODY);
		int paths = 3;
		CyclicBarrier start = new CyclicBarrier(paths);
		before = memory.reads();

		List<Future<PathValue>> answers = IntStream.range(0, paths).mapToObj(place -> callers.submit(() -> {
			start.await(10, TimeUnit.SECONDS);
			return idAt(body, place, LIMITS_WITH_SPACE);
		})).toList();

		for (int place = 0; place < paths; place++) {
			assertEquals(new JsonText(Integer.toString(place)), answers.get(place).get(10, TimeUnit.SECONDS));
		}
		long readsOfAllPaths = memory.reads() - before;
		assertTrue(readsOfAllPaths < 2 * readsWithAParse, "3 paths read the measure " + readsOfAllPaths
				+ " times, and 1 path with a parse " + readsWithAParse + " times");
	}

	/** The failure comes at the 100th read, which is in the middle of the parse. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("failures")
	void jsonTextLeavesNoMemoryInUseWhenTheParseFails(String description, Runnable failure,
			Class<? extends Throwable> expected) {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);
		memory.doAtRead(100, failure);

		assertThrowsExactly(expected, () -> idAt(body, 0));

		assertNoMemoryUsed(budget);
		assertEquals(new JsonText("1"), idAt(body, 1));
		body.close();
		assertNoMemoryUsed(budget);
	}

	static Stream<Arguments> failures() {
		return Stream.of(failure("an exception", () -> {
			throw new IllegalArgumentException();
		}, IllegalStateException.class), failure("an error", () -> {
			throw new OutOfMemoryError();
		}, OutOfMemoryError.class));
	}

	private static Arguments failure(String description, Runnable failure, Class<? extends Throwable> expected) {
		return arguments(description, failure, expected);
	}

	/** The parse needs 25 MB. */
	@Test
	void jsonTextLeavesNoMemoryInUseWhenTheParseIsAboveTheMemoryLimit() {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);

		assertEquals(new AboveLimit(ExceededLimit.MEMORY), idAt(body, 0, new PathLimits(20, 5, 10)));

		assertNoMemoryUsed(budget);
	}

	/** The evaluation of the cancelled caller is in the middle of the parse when the body is closed. */
	@Test
	void closeLeavesNoMemoryInUseWhenACancelledPathStillParsesTheBody() throws Exception {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(BODY);
		CountDownLatch inTheParse = memory.stopAtRead(100, release);
		cancelWhenItStops(() -> idAt(body, 0), inTheParse);

		body.close();
		release.countDown();

		assertNoMemoryUsed(budget);
	}

	/** The walk of the cancelled path needs no memory of the budget itself, so the memory in use is the one of the body. */
	@Test
	void closeFreesTheMemoryOnlyAtTheEndOfTheCancelledPathWhenThePathStillReadsTheBody() throws Exception {
		application(HALF_OF_2_GB);
		KeptBody body = threads.keep(LONG_LIST);
		assertEquals(new JsonText("0"), idAt(body, 0));
		long bytesOfTheParse = 80 * BYTES_OF_A_READ;
		assertOnlyBodiesUseMemory(budget, bytesOfTheParse, 2 * bytesOfTheParse);
		memory.allocateBeforeEachRead(0);
		CountDownLatch inTheWalk = memory.stopAtRead(20, release);
		cancelWhenItStops(() -> threads.jsonText(EACH_ID, body, LIMITS), inTheWalk);

		body.close();

		assertOnlyBodiesUseMemory(budget, bytesOfTheParse, 2 * bytesOfTheParse);
		release.countDown();
		assertNoMemoryUsed(budget);
	}

	/** Starts a path, and interrupts its caller when its evaluation stopped. The evaluation is still on its thread then. */
	private static void cancelWhenItStops(Callable<PathValue> path, CountDownLatch stopped) throws Exception {
		FutureTask<PathValue> cancelled = new FutureTask<>(path);
		Thread caller = Thread.ofVirtual().start(cancelled);
		assertTrue(stopped.await(10, TimeUnit.SECONDS), "the evaluation reads the body");
		caller.interrupt();
		assertEquals(CancellationException.class,
				assertThrows(ExecutionException.class, () -> cancelled.get(10, TimeUnit.SECONDS)).getCause().getClass());
	}

	@Test
	void toStringShowsNoValueWhenTheBodyHasACredential() {
		application(HALF_OF_2_GB);
		String credential = "Credential-" + UUID.randomUUID();
		KeptBody body = threads.keep(json("{\"token\": \"" + credential + "\"}"));
		threads.jsonText(InvokerPath.parse("body.$.token"), body, LIMITS);

		assertFalse(body.toString().contains(credential));
	}

	/** 4 threads, a clock that stands still, and a measure that gives the same bytes for each read. */
	private void application(long budgetBytes) {
		budget = new MemoryBudget(budgetBytes);
		threads = new EvaluationThreads(Executors.newFixedThreadPool(4), memory, () -> 0L, budget);
		memory.allocateBeforeEachRead(BYTES_OF_A_READ);
	}

	/** @return a value whose evaluation needs 100 MB */
	private LargeValue largeValue() {
		return new LargeValue(() -> memory.allocate(100 * MB));
	}

	/** The evaluation of a request that needs more than its small part of the memory. */
	private boolean errorConditionApplies() {
		memory.allocateBeforeEachRead(30 * MB);
		return threads.errorConditionApplies(
				List.of(new Response("200", null, null, List.of(new ErrorCondition("body.$.error", true, null, null)))),
				new ReceivedResponse(200, Map.of("Content-Type", List.of("application/json")), "{\"error\": \"locked\"}"),
				System.nanoTime() + Duration.ofSeconds(10).toNanos());
	}

	private PathValue idAt(KeptBody body, int place) {
		return idAt(body, place, LIMITS);
	}

	private PathValue idAt(KeptBody body, int place, PathLimits limits) {
		return threads.jsonText(InvokerPath.parse("body.$.items[" + place + "].id"), body, limits);
	}

	/** @return the JSON text of a list with the numbers from the first one to the one before the end */
	private static String numbers(int first, int end) {
		return IntStream.range(first, end).mapToObj(Integer::toString).collect(Collectors.joining(",", "[", "]"));
	}

}
