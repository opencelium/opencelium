package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The memory that the scripts of the runs and the checks at a save share in QuickJS, and the limits of the preparation of a
 * script.
 * <ul>
 * <li>A preparation has the time and the memory of its run. Above one of them, it gives
 * {@link ScriptPreparation.AboveLimit}.</li>
 * <li>All scripts and all checks at the same time have an eighth of the memory of the process or less. A script takes its
 * full limit at its start, and a check takes 32 MB. Without this memory, a script waits as long as its caller permits, and
 * the wait is no part of its time. A check waits too, and the wait counts for its request.</li>
 * <li>The memory goes to the calls in their order, so small scripts cannot hold back a large one again and again.</li>
 * <li>A script with its memory also waits for a free thread, and this wait is no part of its time either.</li>
 * <li>When an eighth of the memory is smaller than the limit of the run, it is the limit of a script. But 1 script can
 * always have 32 MB.</li>
 * </ul>
 * A process has 8 processors, so that only the memory makes a script wait. Only the test of the wait for a thread has a
 * process with 1 processor and with memory for more scripts. A slow script holds its memory and its thread for 3 seconds,
 * until its time limit. A call that waits for it needs almost this time, and each other call needs some milliseconds.
 */
@Timeout(60)
class QuickJsMemoryTest {

	private static final String SMALL_CODE = "return 5;";

	/** The declaration of 32,000 variables: QuickJS compares each name with each one before it, for many seconds. */
	static final String SLOW_CODE = "let " + IntStream.range(0, 32_000)
		.mapToObj(QuickJsMemoryTest::letter)
		.collect(Collectors.joining(",")) + ";";

	private static final int SLOW_SECONDS = 3;

	/** The shortest time of a call that waits for a slow script, and the longest time of a call that waits for none. */
	private static final Duration A_WAIT = Duration.ofMillis(1_500);

	private static final Duration LONG_WAIT = Duration.ofSeconds(30);

	private static final ScriptPreparation PREPARED = new ScriptPreparation.Prepared();

	private static final ScriptPreparation ABOVE_LIMIT = new ScriptPreparation.AboveLimit();

	/**
	 * QuickJS needs less than 32 MB for the code with 800 patterns, from 32 to 64 MB for the one with 2,000 patterns, and
	 * from 64 to 128 MB for the one with 4,000 patterns.
	 */
	@ParameterizedTest(name = "{2} patterns with {1} MB in a process with {0} MB: in the limit = {3}")
	@CsvSource({ "2048, 128, 4000, true", "2048, 64, 4000, false", "2048, 64, 2000, true", "2048, 32, 2000, false",
			"512, 128, 4000, false", "512, 1000, 4000, false", "512, 1000, 2000, true", "100, 128, 2000, false",
			"100, 128, 800, true" })
	void prepareGivesAboveLimitOnlyWhenTheCodeNeedsMoreMemoryThanTheRunOrTheProcessPermits(int processMb, int limitMb,
			int patterns, boolean inTheLimit) {
		try (QuickJsScriptEngine engine = processWith(8, processMb)) {
			assertEquals(inTheLimit ? PREPARED : ABOVE_LIMIT, prepare(engine, patterns(patterns), 30, limitMb));
		}
	}

	/** A check at a save has 1 second. The upper limit has 2 seconds more for a slow computer. */
	@Test
	void prepareGivesAboveLimitAfterTheTimeOfTheRunAndExaminesTheNextCodeCorrectly() {
		try (QuickJsScriptEngine engine = warmProcessWith(2048)) {
			long start = System.nanoTime();

			ScriptPreparation slow = prepare(engine, SLOW_CODE, 2, 128);

			Duration time = Duration.ofNanos(System.nanoTime() - start);
			assertEquals(ABOVE_LIMIT, slow);
			assertBetween(Duration.ofMillis(1_900), Duration.ofSeconds(4), time, "the time of the slow preparation");
			assertEquals(new ScriptPreparation.Incorrect(2), prepare(engine, "return 5;\nconst y = ;", 2, 128));
			assertEquals(PREPARED, prepare(engine, SMALL_CODE, 2, 128));
		}
	}

	/** An eighth of the memory is 192 MB. The small script has a time limit of 1 second, and it waits longer. */
	@Test
	void prepareWaitsWithoutALossOfItsTimeWhenTheFullLimitsOf2ScriptsAreMoreThanAnEighthOfTheMemory() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1536)) {
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
			long start = System.nanoTime();

			ScriptPreparation small = prepare(engine, SMALL_CODE, 1, 128);

			assertBetween(A_WAIT, LONG_WAIT, Duration.ofNanos(System.nanoTime() - start), "the time of the small script");
			assertEquals(PREPARED, small);
			assertEquals(ABOVE_LIMIT, slow.result());
		}
	}

	/** An eighth of the memory is 256 MB, so 1 processor has memory for both scripts, but only 1 thread. */
	@Test
	void prepareWaitsWithoutALossOfItsTimeWhenAnotherScriptHasTheOnlyThread() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1, 2048)) {
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 64);
			long start = System.nanoTime();

			ScriptPreparation small = prepare(engine, SMALL_CODE, 1, 64);

			assertBetween(A_WAIT, LONG_WAIT, Duration.ofNanos(System.nanoTime() - start), "the time of the small script");
			assertEquals(PREPARED, small);
			assertEquals(ABOVE_LIMIT, slow.result());
		}
	}

	/**
	 * An eighth of the memory is 192 MB. The slow script has 128 MB of it, and the large one waits for the same size. The
	 * last script needs only the 64 MB that are free, so only its place after the large one can make it wait.
	 */
	@Test
	void prepareWaitsBehindALargeScriptThatCameFirstWhenTheFreeMemoryIsOnlySufficientForTheSmallOne() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1536)) {
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
			RunningCall<ScriptPreparation> large = RunningCall.start(() -> prepare(engine, SMALL_CODE, 1, 128))
				.untilItWaits();
			long start = System.nanoTime();

			ScriptPreparation small = prepare(engine, SMALL_CODE, 1, 64);

			assertBetween(A_WAIT, LONG_WAIT, Duration.ofNanos(System.nanoTime() - start), "the time of the small script");
			assertEquals(PREPARED, small);
			assertEquals(PREPARED, large.result());
			assertEquals(ABOVE_LIMIT, slow.result());
		}
	}

	/** An eighth of the memory is 192 MB, and the 2 limits are 128 MB and 64 MB. */
	@Test
	void prepareDoesNotWaitWhenTheLimitsOf2ScriptsAreAnEighthOfTheMemory() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1536)) {
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
			long start = System.nanoTime();

			ScriptPreparation small = prepare(engine, SMALL_CODE, 1, 64);

			assertBetween(Duration.ZERO, A_WAIT, Duration.ofNanos(System.nanoTime() - start),
					"the time of the small script");
			assertEquals(PREPARED, small);
			assertEquals(ABOVE_LIMIT, slow.result());
		}
	}

	/** An eighth of the memory is 256 MB. The third script would wait 6 seconds if the first 2 had to work in sequence. */
	@Test
	void prepareWaitsForOnly1OfThe2ScriptsThatWorkAtTheSameTimeWhenTheyHaveAnEighthOfTheMemory() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(2048)) {
			RunningCall<ScriptPreparation> first = startASlowScript(engine, 128);
			RunningCall<ScriptPreparation> second = startASlowScript(engine, 128);
			long start = System.nanoTime();

			ScriptPreparation third = prepare(engine, SMALL_CODE, 1, 128);

			assertBetween(A_WAIT, Duration.ofSeconds(5), Duration.ofNanos(System.nanoTime() - start),
					"the time of the third script");
			assertEquals(PREPARED, third);
			assertEquals(ABOVE_LIMIT, first.result());
			assertEquals(ABOVE_LIMIT, second.result());
		}
	}

	/** The slow script has the full eighth of the memory, 128 MB. */
	@Test
	void checkWaitsForTheScriptOfARunAndTakesTheWaitFromItsBudgetWhenTheMemoryHasNoSpaceForIt() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
			WaitBudget tooShort = new WaitBudget(Duration.ofMillis(100));
			WaitBudget budget = new WaitBudget(LONG_WAIT);

			assertEquals(new ScriptCheck.NoFreeThread(), engine.check(SMALL_CODE, List.of(), tooShort));
			assertEquals(new ScriptCheck.Correct(), engine.check(SMALL_CODE, List.of(), budget));

			assertEquals(Duration.ZERO, tooShort.remaining(), "the short budget after the wait");
			assertBetween(Duration.ZERO, LONG_WAIT.minus(A_WAIT), budget.remaining(), "the long budget after the wait");
			assertEquals(ABOVE_LIMIT, slow.result());
		}
	}

	/** An eighth of the memory is 160 MB: 128 MB for the script, and 32 MB for the check. */
	@Test
	void checkDoesNotWaitWhenTheMemoryHasSpaceForItNextToTheScriptOfARun() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1280)) {
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
			WaitBudget budget = new WaitBudget(LONG_WAIT);

			assertEquals(new ScriptCheck.Correct(), engine.check(SMALL_CODE, List.of(), budget));

			assertBetween(LONG_WAIT.minus(A_WAIT), LONG_WAIT, budget.remaining(), "the budget after the check");
			assertEquals(ABOVE_LIMIT, slow.result());
		}
	}

	/** The slow script needs 3 seconds and the caller can wait 30 seconds, so only the close can end the wait. */
	@Test
	void prepareThrowsCancellationExceptionWhenTheScriptEngineClosesWhileTheScriptWaitsForItsMemory() {
		QuickJsScriptEngine engine = warmProcessWith(1024);
		RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
		RunningCall<ScriptPreparation> waiting = RunningCall.start(() -> prepare(engine, SMALL_CODE, 1, 128))
			.untilItWaits();

		engine.close();

		assertEquals(CancellationException.class, waiting.failure().getClass());
		assertEquals(CancellationException.class, slow.failure().getClass());
	}

	private static QuickJsScriptEngine processWith(int processors, long memoryMb) {
		return new QuickJsScriptEngine(processors, memoryMb * 1024 * 1024);
	}

	private static QuickJsScriptEngine warmProcessWith(long memoryMb) {
		return warmProcessWith(8, memoryMb);
	}

	/** The first script of a process is slow, because the JVM loads the sandbox. So a small one comes before the test. */
	private static QuickJsScriptEngine warmProcessWith(int processors, long memoryMb) {
		QuickJsScriptEngine engine = processWith(processors, memoryMb);
		assertEquals(PREPARED, prepare(engine, SMALL_CODE, 30, 32));
		return engine;
	}

	private static RunningCall<ScriptPreparation> startASlowScript(QuickJsScriptEngine engine, int limitMb) {
		return RunningCall.start(() -> prepare(engine, SLOW_CODE, SLOW_SECONDS, limitMb)).untilItWaits();
	}

	private static ScriptPreparation prepare(QuickJsScriptEngine engine, String code, int seconds, int memoryMb) {
		return engine.prepare(code, List.of(), new ScriptLimits(seconds, memoryMb), new WaitBudget(LONG_WAIT));
	}

	/** A variable name of 1 letter: a Chinese one, and then a Korean one. */
	private static String letter(int index) {
		int chinese = 20_900;
		return Character.toString(index < chinese ? '\u4E00' + index : '\uAC00' + index - chinese);
	}

	/** A list of regular expressions. QuickJS writes out all letters of Unicode for each of them. */
	private static String patterns(int number) {
		return "return [" + "/\\p{L}/u,".repeat(number) + "];";
	}

	private static void assertBetween(Duration smallest, Duration largest, Duration actual, String name) {
		assertTrue(actual.compareTo(smallest) >= 0 && actual.compareTo(largest) <= 0,
				name + " is " + actual + ", not from " + smallest + " to " + largest);
	}

}
