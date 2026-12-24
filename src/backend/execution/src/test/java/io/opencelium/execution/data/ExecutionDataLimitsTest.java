package io.opencelium.execution.data;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static io.opencelium.execution.testsupport.fixture.RunFixture.DEFAULT_LIMITS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An answer above a limit is an error that names the limit:
 * <ul>
 * <li>The limits are the size of the body that a path reads, 1,000 levels of that body, the time of the evaluation, and
 * the memory of the evaluation. The {@code ?} of a reference does not hide the error.</li>
 * <li>Only the question above the limit gets the error. The other questions of the run and the other runs get their
 * answers, also during a long evaluation.</li>
 * <li>The value of each reference has its own time. The run finds the error when the node ends, but the error has no
 * effect until a node asks for that value.</li>
 * <li>A cancelled node is not above a limit: the end of the node gives a {@link CancellationException}, and the run
 * keeps nothing of its result.</li>
 * <li>A run keeps the limits from its start, so a changed setting applies only to a run that starts later.</li>
 * </ul>
 */
class ExecutionDataLimitsTest {

	private static final PathLimits ONE_MB = new PathLimits(1, 5, 1000);

	/** The threads of the evaluations of 2 runs; a test gives the clock and the memory measure. */
	private final ExecutorService executor = Executors.newFixedThreadPool(2);

	/** The time of a test with its own clock, in nanoseconds. */
	private final AtomicLong now = new AtomicLong();

	/** The clock goes 1 hour forward, so that an evaluation that a failed test left ends too. */
	@AfterEach
	void stopTheEvaluations() {
		now.addAndGet(Duration.ofHours(1).toNanos());
		executor.shutdownNow();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAboveALimit")
	void answerNamesTheLimitWhenTheBodyIsAboveIt(ExceededLimit limit, ReceivedResponse response) {
		RunFixture run = RunFixture.start(threads(), ONE_MB, "{#large_1.rs.body.$.id}").nodeEnds("large_1", response);

		assertEquals(new AboveLimit(limit), run.ask("{#large_1.rs.body.$.id}"));
	}

	static Stream<Arguments> bodiesAboveALimit() {
		return Stream.of(arguments(ExceededLimit.RESPONSE_SIZE, ResponseFixture.jsonOfBytes(MB + 1)),
				arguments(ExceededLimit.LEVELS, ResponseFixture.jsonOfLevels(1001)));
	}

	/** Each read of the clock moves it by 10 ms, so the endless path reaches 5 seconds in a short real time. */
	@Test
	void answerNamesTheTimeLimitWhenTheEvaluationNeedsMoreTime() {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
				() -> now.addAndGet(Duration.ofMillis(10).toNanos()));
		RunFixture run = RunFixture.start(threads, DEFAULT_LIMITS, endlessQuestion())
			.nodeEnds("deep_1", ResponseFixture.deepArrays());

		assertEquals(new AboveLimit(ExceededLimit.TIME), run.ask(endlessQuestion()));
	}

	/** Each read of the measure gives 2 MB more, and the walk through 10,000 items reads it some hundred times. */
	@Test
	void answerNamesTheMemoryLimitWhenTheEvaluationAllocatesMoreMemory() {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB));
		RunFixture run = RunFixture.start(threads, new PathLimits(20, 5, 128), "{#getCIs_1.rs.body.$..id}")
			.nodeEnds("getCIs_1", ResponseFixture.jsonOfItems(10_000));

		assertEquals(new AboveLimit(ExceededLimit.MEMORY), run.ask("{#getCIs_1.rs.body.$..id}"));
	}

	/**
	 * The path gives each of the 999 values in the body. The text of 1 MB is a part of each value, so the kept text of
	 * this list has 999 MB.
	 */
	@Test
	void answerNamesTheMemoryLimitWhenTheKeptTextIsMuchLargerThanTheBody() {
		String body = "[".repeat(999) + "\"" + "x".repeat(MB) + "\"" + "]".repeat(999);
		try (EvaluationThreads threads = new EvaluationThreads()) {
			RunFixture run = RunFixture
				.start(threads, new PathLimits(20, 5, 128), "{#getCIs_1.rs.body.$..*}", "{#getCIs_1.rs.status}")
				.nodeEnds("getCIs_1", json(body));

			assertAll(() -> assertEquals(Set.of("200"), run.data().keptValues()),
					() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY), run.ask("{#getCIs_1.rs.body.$..*}")));
		}
	}

	@Test
	void answerGivesTheErrorWhenTheReferencePermitsAMissingValue() {
		RunFixture run = RunFixture.start(threads(), ONE_MB, "{#large_1.rs.body.$.id?}")
			.nodeEnds("large_1", ResponseFixture.jsonOfBytes(MB + 1));

		assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask("{#large_1.rs.body.$.id?}"));
	}

	/** Only a path that reads the body has the limit of the body. */
	@Test
	void answerGivesTheOtherValuesOfTheRunWhenABodyIsAboveTheLimit() {
		RunFixture run = RunFixture
			.start(threads(), ONE_MB, "{#large_1.rs.body.$.text}", "{#large_1.rs.header.$['Content-Type']}",
					"{#getCI_1.rs.body.$.title}")
			.nodeEnds("large_1", ResponseFixture.jsonOfBytes(MB + 1))
			.nodeEnds("getCI_1", json("{\"title\": \"Router\"}"));

		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask("{#large_1.rs.body.$.text}")),
				() -> assertEquals(new Value("application/json", false),
						run.ask("{#large_1.rs.header.$['Content-Type']}")),
				() -> assertEquals(new Value("Router", false), run.ask("{#getCI_1.rs.body.$.title}")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAboveALimit")
	void nodeEndedGivesNoErrorWhenTheBodyIsAboveTheLimitUntilANodeAsks(ExceededLimit limit,
			ReceivedResponse response) {
		RunFixture run = RunFixture
			.start(threads(), ONE_MB,
					Map.of("skipped_1", List.of("{#large_1.rs.body.$.text}"), "reader_1",
							List.of("{#large_1.rs.status}", "{#large_1.rs.body.$.id}")))
			.nodeEnds("large_1", response);
		assertEquals(Set.of("200"), run.data().keptValues());

		run.readsEnd("skipped_1");

		assertSameDigits("200", assertInstanceOf(Value.class, run.ask("{#large_1.rs.status}")).value());
		assertEquals(new AboveLimit(limit), run.ask("{#large_1.rs.body.$.id}"));
	}

	/**
	 * Each read of the clock moves it by 10 ms, so the endless path uses its 5 seconds. The 2 other values are before it
	 * and after it in the references of the reader.
	 */
	@Test
	void nodeEndedKeepsTheOtherValuesOfTheNodeWhenAPathReachesTheTimeLimit() {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
				() -> now.addAndGet(Duration.ofMillis(10).toNanos()));
		RunFixture run = RunFixture
			.start(threads, DEFAULT_LIMITS, "{#deep_1.rs.body.$.id}", endlessQuestion(),
					"{#deep_1.rs.header.$['Content-Type']}")
			.nodeEnds("deep_1", ResponseFixture.jsonOfLevels(1000));

		assertAll(() -> assertEquals(Set.of("4711", "\"application/json\""), run.data().keptValues()),
				() -> assertSameDigits("4711",
						assertInstanceOf(Value.class, run.ask("{#deep_1.rs.body.$.id}")).value()),
				() -> assertEquals(new AboveLimit(ExceededLimit.TIME), run.ask(endlessQuestion())));
	}

	/**
	 * The clock stands still until the test moves it, so the endless path of the first run is still in its evaluation
	 * when the node of the second run ends and that run gets its answer. The memory measure tells the start of that
	 * evaluation.
	 */
	@Test
	void answerOfAnotherRunContinuesWhenAnEvaluationReachesTheTimeLimit() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		EvaluationThreads threads = new EvaluationThreads(executor, () -> {
			started.countDown();
			return 0L;
		}, now::get);
		RunFixture slow = RunFixture.start(threads, DEFAULT_LIMITS, endlessQuestion());
		RunFixture other = RunFixture.start(threads, DEFAULT_LIMITS, "{#getCI_1.rs.body.$.title}");
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<ValueAnswer> slowAnswer = nodes
				.submit(() -> slow.nodeEnds("deep_1", ResponseFixture.deepArrays()).ask(endlessQuestion()));
			try {
				assertTrue(started.await(10, TimeUnit.SECONDS), "the evaluation of the first run started");
				other.nodeEnds("getCI_1", json("{\"title\": \"Router\"}"));
				assertEquals(new Value("Router", false), other.ask("{#getCI_1.rs.body.$.title}"));
				assertFalse(slowAnswer.isDone(), "the first run has no answer yet");
			}
			finally {
				// The end of the endless path, also after a failed assertion: the close of the executor waits for it.
				now.addAndGet(Duration.ofSeconds(6).toNanos());
			}

			assertEquals(new AboveLimit(ExceededLimit.TIME), slowAnswer.get(10, TimeUnit.SECONDS));
			assertEquals(new Value("Router", false), other.ask("{#getCI_1.rs.body.$.title}"));
		}
	}

	/**
	 * The clock stands still, so the endless path is in its evaluation when the node is cancelled. The memory measure
	 * tells the start of that evaluation. The status code needs no evaluation, and the run does not keep it either: the
	 * answers are the ones of a node without a result.
	 */
	@Test
	@Timeout(30)
	void nodeEndedThrowsCancellationExceptionAndKeepsNothingWhenTheNodeIsCancelledDuringAnEvaluation()
			throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		EvaluationThreads threads = new EvaluationThreads(executor, () -> {
			started.countDown();
			return 0L;
		}, now::get);
		RunFixture run = RunFixture.start(threads, DEFAULT_LIMITS, "{#deep_1.rs.status}", endlessQuestion());
		AtomicBoolean interrupted = new AtomicBoolean();
		FutureTask<RunFixture> node = new FutureTask<>(() -> {
			try {
				return run.nodeEnds("deep_1", ResponseFixture.deepArrays());
			}
			finally {
				interrupted.set(Thread.currentThread().isInterrupted());
				// An end without an evaluation fails the test at once, and not at the end of the wait below.
				started.countDown();
			}
		});

		Thread thread = Thread.ofVirtual().start(node);
		assertTrue(started.await(10, TimeUnit.SECONDS), "the evaluation started, or the node ended");
		thread.interrupt();

		Throwable failure = assertThrows(ExecutionException.class, () -> node.get(10, TimeUnit.SECONDS)).getCause();
		assertAll(() -> assertEquals(CancellationException.class, failure.getClass()),
				() -> assertNull(failure.getCause()),
				() -> assertTrue(interrupted.get(), "the interrupt flag of the thread"),
				() -> assertEquals(Set.of(), run.data().keptValues()),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask(endlessQuestion())),
				() -> assertEquals(new Missing(MissingReason.NOT_EXECUTED), run.ask("{#deep_1.rs.status}")));
	}

	/** The second run starts after the change of the size limit from 1 MB to the value. */
	@ParameterizedTest(name = "1 MB -> {0} MB")
	@ValueSource(ints = { 2, 20 })
	void answerKeepsTheLimitOfTheStartOfItsRunWhenALaterRunHasAnotherLimit(int laterLimitMb) {
		EvaluationThreads threads = threads();
		ReceivedResponse response = ResponseFixture.jsonOfBytes(MB + 1);
		RunFixture first = RunFixture.start(threads, ONE_MB, "{#large_1.rs.body.$.id}").nodeEnds("large_1", response);
		RunFixture later = RunFixture
			.start(threads, new PathLimits(laterLimitMb, 5, 1000), "{#large_1.rs.body.$.id}")
			.nodeEnds("large_1", response);

		assertAll(
				() -> assertSameDigits("4711",
						assertInstanceOf(Value.class, later.ask("{#large_1.rs.body.$.id}")).value()),
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE),
						first.ask("{#large_1.rs.body.$.id}")));
	}

	/** The real clock and a measure without memory, so only the size and the levels of a body are above a limit. */
	private EvaluationThreads threads() {
		return new EvaluationThreads(executor, () -> 0L);
	}

	private static String endlessQuestion() {
		return "{#deep_1.rs.body." + ResponseFixture.ENDLESS_PATH + "}";
	}

}
