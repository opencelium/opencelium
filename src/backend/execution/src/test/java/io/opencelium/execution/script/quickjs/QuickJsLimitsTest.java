package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The limits of the check of a code with QuickJS.
 * <ul>
 * <li>A check has 1 second and 32 MB of memory. A check above a limit and code that is too deep for QuickJS give
 * {@link ScriptCheck.AboveLimit}, and the same thread examines the next code correctly.</li>
 * <li>A check that gets no thread in the time of its budget gives {@link ScriptCheck.NoFreeThread}. The budget counts only
 * the wait for a thread, and the second of a check starts after this wait.</li>
 * <li>The script engine has 1 thread for each processor or less. The memory limits of all threads together are an eighth of
 * the memory of the process or less, but there is always 1 thread.</li>
 * <li>An interrupt of the caller and the close of the script engine end the call with a {@link CancellationException}. The
 * thread of the caller keeps its interrupt flag.</li>
 * </ul>
 * Each code has 50,000 characters or less, the limit of a script. The script engine of most tests has only 1 thread, so
 * that the next check uses the thread of the check before it.
 */
@Timeout(60)
class QuickJsLimitsTest {

	private static final String SMALL_CODE = "return 5;";

	/** The declaration of 24,000 variables: QuickJS compares each name with each one before it, for many seconds. */
	private static final String SLOW_CODE = "let " + IntStream.range(0, 24_000)
		.mapToObj(QuickJsLimitsTest::letter)
		.collect(Collectors.joining(",")) + ";";

	private static final Duration LONG_WAIT = Duration.ofSeconds(30);

	/** Longer than the 1 second of OpenCelium, so that a busy computer does not end a check too early. */
	private static final Duration LONG_CHECK = Duration.ofSeconds(4);

	private static final long MB = 1024 * 1024;

	@AutoClose
	private static final QuickJsScriptEngine ONE_THREAD = new QuickJsScriptEngine(1);

	@AutoClose
	private static final QuickJsScriptEngine ONE_THREAD_WITH_LONG_CHECKS = new QuickJsScriptEngine(1, LONG_CHECK);

	/** The upper limit has 2 seconds more for a slow computer. */
	@Test
	void checkGivesAboveLimitAfter1SecondWhenTheCheckNeedsMoreTime() {
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE));
		long start = System.nanoTime();

		ScriptCheck result = check(SLOW_CODE);

		Duration time = Duration.ofNanos(System.nanoTime() - start);
		assertEquals(new ScriptCheck.AboveLimit(), result);
		assertBetween(Duration.ofMillis(900), Duration.ofSeconds(3), time, "the time of the check");
	}

	/** The interrupt that stops a check belongs to the thread of the script engine and never to the thread of a request. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesAboveALimit")
	void checkGivesAboveLimitAndExaminesTheNextCodeCorrectlyWhenACodeIsAboveALimit(String limit, String code) {
		assertTrue(code.length() <= 50_000, "the code is not longer than a script can be");

		assertEquals(new ScriptCheck.AboveLimit(), check(code));

		assertFalse(Thread.currentThread().isInterrupted(), "the interrupt of the thread of the caller");
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE));
		assertEquals(new ScriptCheck.Incorrect("unexpected token in expression: ';'", 1), check("const y = ;"));
	}

	/** The code above the memory limit needs less than 1 second, so only the memory can stop its check. */
	static Stream<Arguments> codesAboveALimit() {
		return Stream.of(arguments("time", SLOW_CODE), arguments("memory", patterns(2_000)),
				arguments("depth of parentheses", "return " + nested("(", "5", ")", 24_000) + ";"),
				arguments("depth of lists", "return " + nested("[", "5", "]", 24_000) + ";"),
				arguments("depth of blocks", nested("{", "", "}", 24_000)),
				arguments("depth of functions", nested("(()=>{", "", "})()", 4_900)));
	}

	/**
	 * The patterns need approximately 20 MB, and the 100 levels are far more than a usual code has. The check has 4
	 * seconds, so this test shows only the limits of the memory and of the depth.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesInTheLimits")
	void checkGivesCorrectWhenALargeCodeIsInTheLimits(String kind, String code) {
		assertTrue(code.length() <= 50_000, "the code is not longer than a script can be");

		assertEquals(new ScriptCheck.Correct(), check(ONE_THREAD_WITH_LONG_CHECKS, code));
	}

	static Stream<Arguments> codesInTheLimits() {
		return Stream.of(arguments("50,000 characters of statements", "a.b = c(5) + 1;\n".repeat(3_125)),
				arguments("the memory of many patterns", patterns(800)),
				arguments("100 parentheses", "return " + nested("(", "5", ")", 100) + ";"),
				arguments("100 lists", "return " + nested("[", "5", "]", 100) + ";"),
				arguments("100 blocks", nested("if (a) {", "", "}", 100)),
				arguments("100 functions", nested("(() => {", "", "})()", 100)));
	}

	/**
	 * The test holds the only thread until the check has its result, so the check cannot get it. The upper limit of the wait
	 * has almost 3 seconds more for a slow computer.
	 */
	@Test
	void checkGivesNoFreeThreadAfterItsBudgetWhenEachThreadIsBusy() {
		ThreadPoolExecutor pool = QuickJsScriptEngine.fixedPool(1);
		CountDownLatch release = new CountDownLatch(1);
		pool.execute(() -> holdTheThreadUntil(release));
		try (QuickJsScriptEngine engine = new QuickJsScriptEngine(pool, System::nanoTime)) {
			WaitBudget budget = new WaitBudget(Duration.ofMillis(100));
			long start = System.nanoTime();

			ScriptCheck result = engine.check(SMALL_CODE, List.of(), budget);

			Duration time = Duration.ofNanos(System.nanoTime() - start);
			assertEquals(new ScriptCheck.NoFreeThread(), result);
			assertBetween(Duration.ofMillis(100), Duration.ofSeconds(3), time, "the wait");
			assertEquals(Duration.ZERO, budget.remaining(), "the budget after the wait");
			release.countDown();
			assertEquals(new ScriptCheck.Correct(), check(engine, SMALL_CODE), "the check after the busy time");
		}
	}

	/** The clock of the test moves 2 seconds between the start and the end of the wait. */
	@Test
	void checkTakesTheTimeOfItsWaitFromTheBudget() {
		AtomicLong clock = new AtomicLong();
		try (QuickJsScriptEngine engine = new QuickJsScriptEngine(QuickJsScriptEngine.fixedPool(1),
				() -> clock.getAndAdd(Duration.ofSeconds(2).toNanos()))) {
			WaitBudget budget = new WaitBudget(LONG_WAIT);

			assertEquals(new ScriptCheck.Correct(), engine.check(SMALL_CODE, List.of(), budget));

			assertEquals(LONG_WAIT.minusSeconds(2), budget.remaining());
		}
	}

	/**
	 * The library puts the full code into the text of its exceptions, so the script engine shows only the classes of a
	 * failure. The names of the inputs fail here, because no code is known that makes QuickJS itself fail.
	 */
	@Test
	void checkThrowsIllegalStateExceptionWithOnlyTheClassesWhenTheCheckItselfFails() {
		String marker = "Marker_1";
		List<InputName> failing = new AbstractList<>() {

			@Override
			public InputName get(int index) {
				throw new UnsupportedOperationException(marker, new ArithmeticException(marker));
			}

			@Override
			public int size() {
				return 1;
			}

		};

		IllegalStateException failure = assertThrowsExactly(IllegalStateException.class,
				() -> ONE_THREAD.check(SMALL_CODE, failing, new WaitBudget(LONG_WAIT)));

		assertNull(failure.getCause(), "the cause, which can hold a part of the code");
		assertTrue(failure.getMessage().contains("java.lang.UnsupportedOperationException"), failure.getMessage());
		assertTrue(failure.getMessage().contains("java.lang.ArithmeticException"), failure.getMessage());
		assertFalse(failure.getMessage().contains(marker), failure.getMessage());
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE), "the check after the failure");
	}

	/** The 2 slow checks need the only thread for 2 seconds. The third check has its own second after this wait. */
	@Test
	void checkGivesCorrectAndTakesItsWaitFromTheBudgetWhenAThreadGetsFreeInTime() throws Exception {
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE));
		RunningCall<ScriptCheck> first = RunningCall.start(() -> check(SLOW_CODE)).untilItWaits();
		RunningCall<ScriptCheck> second = RunningCall.start(() -> check(SLOW_CODE)).untilItWaits();
		WaitBudget budget = new WaitBudget(LONG_WAIT);

		ScriptCheck result = ONE_THREAD.check(SMALL_CODE, List.of(), budget);

		assertEquals(new ScriptCheck.Correct(), result);
		assertBetween(Duration.ofSeconds(20), LONG_WAIT.minusMillis(500), budget.remaining(), "the budget after the wait");
		assertEquals(new ScriptCheck.AboveLimit(), first.result(), "the first slow check");
		assertEquals(new ScriptCheck.AboveLimit(), second.result(), "the second slow check");
	}

	/** The check needs 4 seconds, and its thread is free. */
	@Test
	void checkTakesNothingFromTheBudgetWhenItDoesNotWait() {
		assertEquals(new ScriptCheck.Correct(), check(ONE_THREAD_WITH_LONG_CHECKS, SMALL_CODE));
		WaitBudget budget = new WaitBudget(LONG_WAIT);

		assertEquals(new ScriptCheck.AboveLimit(), ONE_THREAD_WITH_LONG_CHECKS.check(SLOW_CODE, List.of(), budget));

		assertBetween(LONG_WAIT.minusSeconds(3), LONG_WAIT, budget.remaining(), "the budget after the check");
	}

	/** The slow check keeps its thread for 4 seconds. The budget of the second check shows that it did not wait. */
	@Test
	void checkTakesAlmostNothingFromTheBudgetWhenASlowCheckHoldsOnly1Of2Threads() throws Exception {
		try (QuickJsScriptEngine twoThreads = new QuickJsScriptEngine(2, LONG_CHECK)) {
			assertEquals(new ScriptCheck.Correct(), check(twoThreads, SMALL_CODE));
			RunningCall<ScriptCheck> slow = RunningCall.start(() -> check(twoThreads, SLOW_CODE)).untilItWaits();
			WaitBudget budget = new WaitBudget(LONG_WAIT);

			ScriptCheck result = twoThreads.check(SMALL_CODE, List.of(), budget);

			assertEquals(new ScriptCheck.Correct(), result);
			assertBetween(LONG_WAIT.minusSeconds(3), LONG_WAIT, budget.remaining(), "the budget after the check");
			assertEquals(new ScriptCheck.AboveLimit(), slow.result(), "the slow check");
		}
	}

	/** The 2 slow checks need the only thread for 2 seconds, and the interrupt ends the wait before that. */
	@Test
	void checkThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedWhileItWaitsForAThread()
			throws Exception {
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE));
		RunningCall<ScriptCheck> first = RunningCall.start(() -> check(SLOW_CODE)).untilItWaits();
		RunningCall<ScriptCheck> second = RunningCall.start(() -> check(SLOW_CODE)).untilItWaits();
		RunningCall<Boolean> caller = RunningCall.start(() -> interruptFlagAfterTheStopOf(SMALL_CODE)).untilItWaits();

		caller.interrupt();

		assertTrue(caller.result(), "the interrupt flag of the caller");
		assertFalse(second.hasEnded(), "the caller waited until a thread was free");
		assertEquals(new ScriptCheck.AboveLimit(), first.result(), "the first slow check");
		assertEquals(new ScriptCheck.AboveLimit(), second.result(), "the second slow check");
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE), "the check after the interrupt");
	}

	@Test
	void checkThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedDuringItsCheck()
			throws Exception {
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE));
		RunningCall<Boolean> caller = RunningCall.start(() -> interruptFlagAfterTheStopOf(SLOW_CODE)).untilItWaits();

		caller.interrupt();

		assertTrue(caller.result(), "the interrupt flag of the caller");
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE), "the check after the interrupt");
	}

	/** A small check can end before its caller waits for it. The caller must see its interrupt also then. */
	@Test
	void checkThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedBeforeTheCall()
			throws Exception {
		RunningCall<Boolean> caller = RunningCall.start(() -> {
			Thread.currentThread().interrupt();
			return interruptFlagAfterTheStopOf(SMALL_CODE);
		});

		assertTrue(caller.result(), "the interrupt flag of the caller");
		assertEquals(new ScriptCheck.Correct(), check(SMALL_CODE), "the check after the interrupt");
	}

	/** The first caller waits for the end of its slow check, and the second one waits for the only thread. */
	@Test
	void checkThrowsCancellationExceptionWhenTheScriptEngineClosesDuringTheCall() {
		QuickJsScriptEngine engine = new QuickJsScriptEngine(1);
		assertEquals(new ScriptCheck.Correct(), check(engine, SMALL_CODE));
		RunningCall<ScriptCheck> examined = RunningCall.start(() -> check(engine, SLOW_CODE)).untilItWaits();
		RunningCall<ScriptCheck> waiting = RunningCall.start(() -> check(engine, SMALL_CODE)).untilItWaits();

		engine.close();

		assertStopped(waiting.failure());
		assertStopped(examined.failure());
	}

	@Test
	void checkThrowsCancellationExceptionWhenTheScriptEngineIsClosed() {
		QuickJsScriptEngine engine = new QuickJsScriptEngine(1);

		engine.close();

		assertStopped(assertThrowsExactly(CancellationException.class, () -> check(engine, SMALL_CODE)));
	}

	@ParameterizedTest(name = "{0} processors, {1} MB: {2} threads")
	@CsvSource({ "8, 100, 1", "8, 256, 1", "8, 511, 1", "8, 512, 2", "8, 1024, 4", "8, 1500, 5", "8, 2048, 8", "8, 16384, 8",
			"4, 2048, 4", "1, 16384, 1", "16, 2048, 8" })
	void poolSizeGivesTheThreadsWhoseMemoryLimitsAreAnEighthOfTheMemoryOrLess(int processors, long memoryMb,
			int threads) {
		assertEquals(threads, QuickJsScriptEngine.poolSize(processors, memoryMb * MB));
	}

	private static ScriptCheck check(String code) {
		return check(ONE_THREAD, code);
	}

	private static ScriptCheck check(ScriptEngine engine, String code) {
		return engine.check(code, List.of(), new WaitBudget(LONG_WAIT));
	}

	/**
	 * Examines the code on the current thread, which the test interrupts.
	 *
	 * @return the interrupt flag of the thread after the exception
	 */
	private static boolean interruptFlagAfterTheStopOf(String code) {
		assertStopped(assertThrowsExactly(CancellationException.class, () -> check(code)));
		return Thread.currentThread().isInterrupted();
	}

	/** Holds the current thread until the latch opens or the script engine closes. */
	private static void holdTheThreadUntil(CountDownLatch latch) {
		try {
			latch.await();
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
	}

	private static void assertStopped(Throwable failure) {
		assertEquals(CancellationException.class, failure.getClass());
		assertNull(failure.getCause(), "the cause, which can hold a part of the code");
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

	private static String nested(String open, String middle, String close, int levels) {
		return open.repeat(levels) + middle + close.repeat(levels);
	}

	private static void assertBetween(Duration smallest, Duration largest, Duration actual, String name) {
		assertTrue(actual.compareTo(smallest) >= 0 && actual.compareTo(largest) <= 0,
				name + " is " + actual + ", not from " + smallest + " to " + largest);
	}

}
