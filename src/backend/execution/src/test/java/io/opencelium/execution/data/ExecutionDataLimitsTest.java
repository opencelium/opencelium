package io.opencelium.execution.data;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.AboveLimit;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An answer above a limit is an error that names the limit:
 * <ul>
 * <li>The limits are the size of the body that a path reads, 1,000 levels of that body, the time of the evaluation, and
 * the memory of the evaluation. The {@code ?} of a reference does not hide the error.</li>
 * <li>Only the question above the limit gets the error. The other questions of the run and the other runs get their
 * answers, also during a long evaluation.</li>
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
		RunFixture run = RunFixture.start(threads(), ONE_MB).nodeEnds("large_1", response);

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
		RunFixture run = RunFixture.start(threads, DEFAULT_LIMITS).nodeEnds("deep_1", ResponseFixture.deepArrays());

		assertEquals(new AboveLimit(ExceededLimit.TIME), run.ask(endlessQuestion()));
	}

	/** Each read of the measure gives 2 MB more, and the walk through 10,000 items reads it some hundred times. */
	@Test
	void answerNamesTheMemoryLimitWhenTheEvaluationAllocatesMoreMemory() {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB));
		RunFixture run = RunFixture.start(threads, new PathLimits(20, 5, 128))
			.nodeEnds("getCIs_1", ResponseFixture.jsonOfItems(10_000));

		assertEquals(new AboveLimit(ExceededLimit.MEMORY), run.ask("{#getCIs_1.rs.body.$..id}"));
	}

	@Test
	void answerGivesTheErrorWhenTheReferencePermitsAMissingValue() {
		RunFixture run = RunFixture.start(threads(), ONE_MB).nodeEnds("large_1", ResponseFixture.jsonOfBytes(MB + 1));

		assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask("{#large_1.rs.body.$.id?}"));
	}

	/** Only a path that reads the body has the limit of the body. */
	@Test
	void answerGivesTheOtherValuesOfTheRunWhenABodyIsAboveTheLimit() {
		RunFixture run = RunFixture.start(threads(), ONE_MB)
			.nodeEnds("large_1", ResponseFixture.jsonOfBytes(MB + 1))
			.nodeEnds("getCI_1", json("{\"title\": \"Router\"}"));

		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), run.ask("{#large_1.rs.body.$.text}")),
				() -> assertEquals(new Value("application/json", false),
						run.ask("{#large_1.rs.header.$['Content-Type']}")),
				() -> assertEquals(new Value("Router", false), run.ask("{#getCI_1.rs.body.$.title}")));
	}

	/**
	 * The clock stands still until the test moves it, so the endless path of the first run is still in its evaluation
	 * when the second run gets its answer. The memory measure tells the start of that evaluation.
	 */
	@Test
	void answerOfAnotherRunContinuesWhenAnEvaluationReachesTheTimeLimit() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		EvaluationThreads threads = new EvaluationThreads(executor, () -> {
			started.countDown();
			return 0L;
		}, now::get);
		RunFixture slow = RunFixture.start(threads, DEFAULT_LIMITS).nodeEnds("deep_1", ResponseFixture.deepArrays());
		RunFixture other = RunFixture.start(threads, DEFAULT_LIMITS)
			.nodeEnds("getCI_1", json("{\"title\": \"Router\"}"));
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<ValueAnswer> slowAnswer = nodes.submit(() -> slow.ask(endlessQuestion()));
			try {
				assertTrue(started.await(10, TimeUnit.SECONDS), "the evaluation of the first run started");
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

	/** The second run starts after the change of the size limit from 1 MB to the value. */
	@ParameterizedTest(name = "1 MB -> {0} MB")
	@ValueSource(ints = { 2, 20 })
	void answerKeepsTheLimitOfTheStartOfItsRunWhenALaterRunHasAnotherLimit(int laterLimitMb) {
		EvaluationThreads threads = threads();
		ReceivedResponse response = ResponseFixture.jsonOfBytes(MB + 1);
		RunFixture first = RunFixture.start(threads, ONE_MB).nodeEnds("large_1", response);
		RunFixture later = RunFixture.start(threads, new PathLimits(laterLimitMb, 5, 1000))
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
