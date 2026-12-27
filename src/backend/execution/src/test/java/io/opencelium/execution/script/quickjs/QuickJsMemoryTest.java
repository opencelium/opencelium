package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertAllocatesLessThan;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertHasAtItsPeak;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.inputsOf;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.jsonOfNumberedItems;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The memory that the scripts of the runs and the checks at a save share in QuickJS, and the limits of the preparation and
 * of the run of a script.
 * <ul>
 * <li>A preparation has the time and the memory of its run. Above one of them, it gives
 * {@link ScriptPreparation.AboveLimit}.</li>
 * <li>When a script runs, the text of its inputs is a part of its memory limit. So a larger text leaves less memory for the
 * code.</li>
 * <li>All scripts and all checks at the same time have an eighth of the memory of the process or less. A script takes its
 * full limit for its preparation and for each run, and a check takes 32 MB. Without this memory, a script waits as long as
 * its caller permits, and the wait is no part of its time. A check waits too, and the wait counts for its request.</li>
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

	private static final String ENDLESS_CODE = "while (true) { }";

	/** The declaration of 32,000 variables: QuickJS compares each name with each one before it, for many seconds. */
	static final String SLOW_CODE = "let " + IntStream.range(0, 32_000)
		.mapToObj(QuickJsMemoryTest::letter)
		.collect(Collectors.joining(",")) + ";";

	/** Code that takes all the memory that it can have, and that holds it until the time limit. */
	private static final String FILLS_ITS_MEMORY = """
			const parts = [];
			try {
			  while (true) { parts.push(new Uint8Array(1_000_000)); }
			} catch (error) { }
			while (true) { }""";

	private static final int SLOW_SECONDS = 3;

	/** The shortest time of a call that waits for a slow script, and the longest time of a call that waits for none. */
	private static final Duration A_WAIT = Duration.ofMillis(1_500);

	private static final Duration LONG_WAIT = Duration.ofSeconds(30);

	private static final Class<ScriptPreparation.Prepared> PREPARED = ScriptPreparation.Prepared.class;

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
			ScriptPreparation result = prepare(engine, patterns(patterns), 30, limitMb);

			assertEquals(inTheLimit ? PREPARED : ABOVE_LIMIT.getClass(), result.getClass());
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
			assertInstanceOf(PREPARED, prepare(engine, SMALL_CODE, 2, 128));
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
			assertInstanceOf(PREPARED, small);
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
			assertInstanceOf(PREPARED, small);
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
			assertInstanceOf(PREPARED, small);
			assertInstanceOf(PREPARED, large.result());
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
			assertInstanceOf(PREPARED, small);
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
			assertInstanceOf(PREPARED, third);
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

	/** An input of almost 20 MB, and 128 MB for the script: the largest response and the memory of a run by default. */
	@Test
	void runReadsEachObjectOfAnInputOf20MbWhenTheScriptHas128Mb() {
		String inputs = jsonOfNumberedItems(1, 150_000, 115).body();
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript script = prepared(engine, """
					let ids = 0;
					let letters = 0;
					for (const item of items) {
					  ids += item.id;
					  letters += item.text.length;
					}
					return [items.length, ids, letters];""", 30, 128, "items");

			ScriptOutcome outcome = engine.run(script, UTC, inputsOf(inputs), () -> false);

			assertEquals(valueOf("[150000, 11250075000, 17250000]"),
					valueOf(assertInstanceOf(ScriptOutcome.Returned.class, outcome).json()));
		}
	}

	/** 1 euro sign is sufficient to give each character of the text 2 bytes, in Java and in QuickJS. */
	@Test
	void runReadsAnInputOf13MbWithAEuroSignWhenTheScriptHas128Mb() {
		String items = jsonOfNumberedItems(1, 97_500, 115).body();
		String inputs = items.substring(0, items.length() - 1) + ",\"price\":\"5 \u20ac\"}";
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript script = prepared(engine, "return [items.length, price];", 30, 128, "items", "price");

			ScriptOutcome outcome = engine.run(script, UTC, inputsOf(inputs), () -> false);

			assertEquals(valueOf("[97500, \"5 \u20ac\"]"),
					valueOf(assertInstanceOf(ScriptOutcome.Returned.class, outcome).json()));
		}
	}

	/**
	 * The text of the input has 20 MB, so the sandbox can have 108 MB. A sandbox with the full limit next to the text would
	 * need 148 MB. The code fills its memory and holds it until its time limit, so that the test can measure it.
	 */
	@Test
	void runNeedsOnlyTheLimitOfTheScriptWhenTheCodeFillsItsMemoryNextToAnInputOf20Mb() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript script = prepared(engine, FILLS_ITS_MEMORY, 5, 128, "title");

			ScriptOutcome outcome = assertHasAtItsPeak(100L * MB, 138L * MB,
					() -> startARun(engine, script, aTitleOf20Mb()));

			assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, 5), outcome);
		}
	}

	/** An eighth of the memory is 128 MB, the limit of each of the 2 scripts. The first one ends at its time limit. */
	@Test
	void runWaitsForTheEndOfTheScriptThatRunsWhenThisOneHasAnEighthOfTheMemory() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript small = prepared(engine, SMALL_CODE, 1, 128);
			PreparedScript endless = prepared(engine, ENDLESS_CODE, SLOW_SECONDS, 128);
			RunningCall<ScriptOutcome> first = startARun(engine, endless, "{}").untilItWaits();
			long start = System.nanoTime();

			ScriptOutcome second = engine.run(small, UTC, inputsOf("{}"), () -> false);

			assertBetween(A_WAIT, LONG_WAIT, Duration.ofNanos(System.nanoTime() - start), "the time of the second script");
			assertEquals(new ScriptOutcome.Returned("5"), second);
			assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, SLOW_SECONDS), first.result());
		}
	}

	/**
	 * An eighth of the memory is 160 MB. The first script has 128 MB of it: 20 MB for the text of its input, and 108 MB for
	 * its sandbox. The second one needs 40 MB, so it would have its memory at once if the text did not count.
	 */
	@Test
	void runWaitsForTheEndOfAnotherScriptWhenOnlyTheTextOfItsInputMakesTheFreeMemoryTooSmall() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1280)) {
			PreparedScript small = prepared(engine, SMALL_CODE, 1, 40);
			PreparedScript endless = prepared(engine, ENDLESS_CODE, SLOW_SECONDS, 128, "title");
			RunningCall<ScriptOutcome> first = startARun(engine, endless, aTitleOf20Mb()).untilItWaits();
			long start = System.nanoTime();

			ScriptOutcome second = engine.run(small, UTC, inputsOf("{}"), () -> false);

			assertBetween(A_WAIT, LONG_WAIT, Duration.ofNanos(System.nanoTime() - start), "the time of the second script");
			assertEquals(new ScriptOutcome.Returned("5"), second);
			assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, SLOW_SECONDS), first.result());
		}
	}

	/** A script that waits must not hold the text of its inputs: 1 run can have many scripts that wait. */
	@Test
	void runAsksForTheInputsOnlyWhenTheScriptHasItsMemory() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript small = prepared(engine, SMALL_CODE, 1, 128);
			PreparedScript endless = prepared(engine, ENDLESS_CODE, SLOW_SECONDS, 128);
			AtomicInteger questions = new AtomicInteger();
			RunningCall<ScriptOutcome> first = startARun(engine, endless, "{}").untilItWaits();

			RunningCall<ScriptOutcome> second = RunningCall.start(() -> engine.run(small, UTC, _ -> {
				questions.incrementAndGet();
				return Optional.of("{}");
			}, () -> false)).untilItWaits();

			assertEquals(0, questions.get(), "the questions for the inputs during the wait");
			assertEquals(new ScriptOutcome.Returned("5"), second.result());
			assertEquals(1, questions.get(), "the questions for the inputs");
			assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, SLOW_SECONDS), first.result());
		}
	}

	/**
	 * The setting is 128 MB, and the script has 128 MB of the large process and 32 MB of the small one. Its memory must hold
	 * 4 copies of the text, so the text can have a quarter of it.
	 */
	@ParameterizedTest(name = "a process with {0} MB")
	@CsvSource({ "1024, 33554432, MEMORY, 128", "256, 8388608, PROCESS_MEMORY, 32" })
	void runAsksForAQuarterOfTheMemoryOfTheScriptAndGivesAboveLimitWhenTheInputsHaveMoreCharacters(int processMb,
			long mostCharacters, Limit limit, int memoryMb) {
		try (QuickJsScriptEngine engine = warmProcessWith(processMb)) {
			AtomicLong most = new AtomicLong();

			ScriptOutcome outcome = engine.run(prepared(engine, SMALL_CODE, 5, 128), UTC, characters -> {
				most.set(characters);
				return Optional.empty();
			}, () -> false);

			assertEquals(new ScriptOutcome.AboveLimit(limit, memoryMb), outcome);
			assertEquals(mostCharacters, most.get(), "the most characters");
			assertEquals(new ScriptOutcome.Returned("5"),
					engine.run(prepared(engine, SMALL_CODE, 5, 128), UTC, inputsOf("{}"), () -> false));
		}
	}

	/**
	 * The patterns without a difference between large and small letters need 62 MB, and the text needs 68 MB or more: outside
	 * the sandbox and as UTF-8 in it. So 128 MB are not sufficient. The library then writes the text over the data of QuickJS,
	 * and QuickJS reads an address from the text. The first text gives an address below zero, as too many calls in each other
	 * do, and the second one gives an address far after the end of the sandbox.
	 */
	@ParameterizedTest(name = "{1} times the text {0}")
	@CsvSource({ "\u00fc, 26000000", "xx\u00fc, 10200000" })
	void runGivesAboveLimitWhenTheSandboxHasNoMemoryForTheTextOfTheInputs(String text, int times) {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript large = prepared(engine, "return [" + "/\\p{L}/iu,".repeat(4_200) + "];", 30, 128, "title");

			ScriptOutcome outcome = engine.run(large, UTC, inputsOf("{\"title\":\"" + text.repeat(times) + "\"}"),
					() -> false);

			assertEquals(new ScriptOutcome.AboveLimit(Limit.MEMORY, 128), outcome);
			assertEquals(new ScriptOutcome.Returned("5"),
					engine.run(prepared(engine, SMALL_CODE, 5, 128), UTC, inputsOf("{}"), () -> false));
		}
	}

	/**
	 * Java needs 2 bytes for each character of these texts, 3 bytes in the buffer for UTF-8, and the bytes of the UTF-8 form.
	 * So the 7.5 million letters need 45 MB and the Chinese characters 60 MB, and the script has 32 MB.
	 */
	@ParameterizedTest(name = "a text of {0} with a euro sign")
	@ValueSource(strings = { "x", "\u754c" })
	void runGivesAboveLimitWithoutACopyOfTheInputsWhenTheCopiesNeedMoreThanTheMemoryOfTheScript(String character) {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript script = prepared(engine, SMALL_CODE, 5, 32);
			byte[] bytecode = ((QuickJsScript) script).bytecode();
			String inputs = "{\"title\":\"\u20ac" + character.repeat(7_500_000) + "\"}";

			assertAllocatesLessThan(MB, () -> QuickJsRun.of(bytecode, UTC, inputsOf(inputs), () -> false, 32L * MB));
			assertEquals(new ScriptOutcome.AboveLimit(Limit.MEMORY, 32),
					engine.run(script, UTC, inputsOf(inputs), () -> false));
		}
	}

	/** The runs and the preparations have 1 eighth of the memory together, and not 1 eighth each. */
	@Test
	void runWaitsForTheEndOfAPreparationWhenItHasAnEighthOfTheMemory() throws Exception {
		try (QuickJsScriptEngine engine = warmProcessWith(1024)) {
			PreparedScript small = prepared(engine, SMALL_CODE, 1, 128);
			RunningCall<ScriptPreparation> slow = startASlowScript(engine, 128);
			long start = System.nanoTime();

			ScriptOutcome outcome = engine.run(small, UTC, inputsOf("{}"), () -> false);

			assertBetween(A_WAIT, LONG_WAIT, Duration.ofNanos(System.nanoTime() - start), "the time of the small script");
			assertEquals(new ScriptOutcome.Returned("5"), outcome);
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

	/** The close interrupts the write of the inputs, so their text is missing. This is no limit of the script. */
	@Test
	void runThrowsCancellationExceptionWhenTheScriptEngineClosesDuringTheWriteOfTheInputs() {
		QuickJsScriptEngine engine = warmProcessWith(1024);
		PreparedScript script = prepared(engine, SMALL_CODE, 5, 32);

		assertThrows(CancellationException.class, () -> engine.run(script, UTC, _ -> {
			engine.close();
			return Optional.empty();
		}, () -> false));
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
		assertInstanceOf(PREPARED, prepare(engine, SMALL_CODE, 30, 32));
		return engine;
	}

	private static RunningCall<ScriptPreparation> startASlowScript(QuickJsScriptEngine engine, int limitMb) {
		return RunningCall.start(() -> prepare(engine, SLOW_CODE, SLOW_SECONDS, limitMb)).untilItWaits();
	}

	private static ScriptPreparation prepare(QuickJsScriptEngine engine, String code, int seconds, int memoryMb,
			String... inputs) {
		return engine.prepare(code, Stream.of(inputs).map(InputName::new).toList(), new ScriptLimits(seconds, memoryMb),
				new WaitBudget(LONG_WAIT));
	}

	private static PreparedScript prepared(QuickJsScriptEngine engine, String code, int seconds, int memoryMb,
			String... inputs) {
		return assertInstanceOf(PREPARED, prepare(engine, code, seconds, memoryMb, inputs)).script();
	}

	/** @return the inputs of a script with 1 text of 20 MB, the input {@code title} */
	private static String aTitleOf20Mb() {
		return "{\"title\":\"" + "x".repeat(20 * MB) + "\"}";
	}

	/** @param inputs the JSON object with the value of each input */
	private static RunningCall<ScriptOutcome> startARun(QuickJsScriptEngine engine, PreparedScript script, String inputs) {
		return RunningCall.start(() -> engine.run(script, UTC, inputsOf(inputs), () -> false));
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
