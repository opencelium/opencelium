package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The preparation of a script for a run accepts the same JavaScript as the check at a save. So this class gives the codes
 * of {@link QuickJsCheckTest} to the preparation, and it expects the same lines. The preparation gives no cause, because
 * the run record must not show a word of the code.
 * <p>
 * An interrupt of the caller ends the preparation and each wait of it. The thread of the caller keeps its interrupt flag,
 * and the next script gets the memory and the thread again. When the script engine itself fails, the exception has only the
 * classes of the failure. {@link QuickJsMemoryTest} has the limits of a preparation.
 */
@Timeout(60)
class QuickJsPrepareTest {

	/** The start of the name of each method that gives the codes. */
	private static final String CHECK_TEST = "io.opencelium.execution.script.quickjs.QuickJsCheckTest#";

	private static final String SMALL_CODE = "return 5;";

	private static final Class<ScriptPreparation.Prepared> PREPARED = ScriptPreparation.Prepared.class;

	/** The limits are far above the time and the memory that each code here needs, except the slow one. */
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	private static final long MB = 1024 * 1024;

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}")
	@MethodSource(CHECK_TEST + "correctCodes")
	void prepareGivesPreparedWhenTheCodeIsTheBodyOfAFunction(String statement, String code) {
		assertInstanceOf(PREPARED, prepare(code, "tickets"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource(CHECK_TEST + "codesWithAMistakeOfARun")
	void prepareRunsNothingAndGivesPreparedWhenOnlyARunWouldFindTheMistake(String code) {
		assertInstanceOf(PREPARED, prepare(code));
	}

	@Test
	void prepareGivesPreparedWhenTheCodeReadsEachOf50Inputs() {
		String[] inputs = IntStream.range(0, 50).mapToObj(i -> "input_" + i + "_" + "a".repeat(90)).toArray(String[]::new);

		assertInstanceOf(PREPARED, prepare("return [" + String.join(", ", inputs) + "];", inputs));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource(CHECK_TEST + "syntaxErrors")
	void prepareGivesTheLineWhenTheCodeHasASyntaxError(String kind, String code, String cause, int line) {
		assertEquals(new ScriptPreparation.Incorrect(line), prepare(code));
	}

	@ParameterizedTest(name = "{index}")
	@MethodSource(CHECK_TEST + "codesWithoutAnEnd")
	void prepareGivesTheLastLineWhenQuickJsFindsTheErrorAfterTheCode(String code, int lastLine) {
		assertEquals(new ScriptPreparation.Incorrect(lastLine), prepare(code));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource({ CHECK_TEST + "incorrectRegularExpressions", CHECK_TEST + "codesWithTheCharacterZero" })
	void prepareGivesIncorrectWithoutALineWhenQuickJsGivesNone(String code) {
		assertEquals(new ScriptPreparation.Incorrect(null), prepare(code));
	}

	/** The text around most of these codes is correct JavaScript again, after a function or after a method. */
	@ParameterizedTest(name = "{0}")
	@MethodSource(CHECK_TEST + "codesThatCloseTheirFunction")
	void prepareGivesIncorrectWithALineOfTheCodeWhenTheCodeClosesItsFunction(String code) {
		Integer line = assertInstanceOf(ScriptPreparation.Incorrect.class, prepare(code)).line();

		assertNotNull(line, "the line");
		assertTrue(line >= 1 && line <= code.lines().count(), "the line " + line);
	}

	/** Without the input, the same code is correct. */
	@Test
	void prepareGivesTheErrorOnlyWhenTheCodeDeclaresAnInputAgain() {
		String code = "const a = 5;\nconst tickets = [];\nreturn tickets;";

		assertInstanceOf(PREPARED, prepare(code, "users"));
		assertEquals(new ScriptPreparation.Incorrect(2), prepare(code, "users", "tickets"));
	}

	/** The names of the inputs fail here, because no code is known that makes QuickJS itself fail. */
	@Test
	void prepareThrowsIllegalStateExceptionWithOnlyTheClassesWhenThePreparationItselfFails() {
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
				() -> ENGINE.prepare(SMALL_CODE, failing, LIMITS, aLongWait()));

		assertNull(failure.getCause(), "the cause, which can hold a part of the code");
		assertTrue(failure.getMessage().contains("java.lang.UnsupportedOperationException"), failure.getMessage());
		assertTrue(failure.getMessage().contains("java.lang.ArithmeticException"), failure.getMessage());
		assertFalse(failure.getMessage().contains(marker), failure.getMessage());
		assertInstanceOf(PREPARED, prepare(SMALL_CODE), "the preparation after the failure");
	}

	/**
	 * The slow script has the only thread or the full eighth of the memory for 5 seconds, and the interrupt ends the wait of
	 * the caller before that. An eighth is 128 MB in the process with 1 processor, sufficient for the 2 scripts with 64 MB,
	 * and it is 64 MB in the other process. The last script takes the full eighth, so the interrupted caller must give its
	 * memory back.
	 */
	@ParameterizedTest(name = "waits for {0}")
	@CsvSource({ "the thread, 1, 1024", "the memory, 8, 512" })
	void prepareThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedDuringAWait(String part,
			int processors, long memoryMb) throws Exception {
		try (QuickJsScriptEngine engine = warmEngine(processors, memoryMb)) {
			RunningCall<ScriptPreparation> slow = RunningCall
				.start(() -> engine.prepare(QuickJsMemoryTest.SLOW_CODE, List.of(), new ScriptLimits(5, 64), aLongWait()))
				.untilItWaits();
			RunningCall<Boolean> caller = RunningCall.start(() -> interruptFlagAfterTheStopOf(engine, SMALL_CODE))
				.untilItWaits();

			caller.interrupt();

			assertTrue(caller.result(), "the interrupt flag of the caller");
			assertFalse(slow.hasEnded(), "the caller waited until the slow script ended");
			assertEquals(new ScriptPreparation.AboveLimit(), slow.result());
			assertInstanceOf(PREPARED, engine.prepare(SMALL_CODE, List.of(), new ScriptLimits(30, 128), aLongWait()),
					"the preparation after the interrupt");
		}
	}

	/**
	 * The processes and the slow script are the ones of the interrupt during a wait. The last script takes the full eighth of
	 * the memory, so the script that got no thread must give its memory back.
	 */
	@ParameterizedTest(name = "waits for {0}")
	@CsvSource({ "the thread, 1, 1024", "the memory, 8, 512" })
	void prepareGivesNoFreeThreadAtTheEndOfTheWaitWhenASlowScriptNeedsMoreTime(String part, int processors,
			long memoryMb) throws Exception {
		try (QuickJsScriptEngine engine = warmEngine(processors, memoryMb)) {
			RunningCall<ScriptPreparation> slow = RunningCall
				.start(() -> engine.prepare(QuickJsMemoryTest.SLOW_CODE, List.of(), new ScriptLimits(5, 64), aLongWait()))
				.untilItWaits();
			WaitBudget wait = new WaitBudget(Duration.ofMillis(100));

			ScriptPreparation result = engine.prepare(SMALL_CODE, List.of(), LIMITS, wait);

			assertFalse(slow.hasEnded(), "the caller waited until the slow script ended");
			assertEquals(new ScriptPreparation.NoFreeThread(), result);
			assertEquals(Duration.ZERO, wait.remaining(), "the time that the caller can still wait");
			assertEquals(new ScriptPreparation.AboveLimit(), slow.result());
			assertInstanceOf(PREPARED, engine.prepare(SMALL_CODE, List.of(), new ScriptLimits(30, 128), aLongWait()),
					"the preparation after the end of the wait");
		}
	}

	/** An eighth of the memory is only sufficient for 1 script, so the interrupted one must give its memory back. */
	@Test
	void prepareThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedDuringItsPreparation()
			throws Exception {
		try (QuickJsScriptEngine engine = warmEngine(8, 512)) {
			RunningCall<Boolean> caller = RunningCall
				.start(() -> interruptFlagAfterTheStopOf(engine, QuickJsMemoryTest.SLOW_CODE))
				.untilItWaits();

			caller.interrupt();

			assertTrue(caller.result(), "the interrupt flag of the caller");
			assertInstanceOf(PREPARED, engine.prepare(SMALL_CODE, List.of(), LIMITS, aLongWait()),
					"the preparation after the interrupt");
		}
	}

	/** A small preparation can end before its caller waits for it. The caller must see its interrupt also then. */
	@Test
	void prepareThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheCallerIsInterruptedBeforeTheCall()
			throws Exception {
		try (QuickJsScriptEngine engine = warmEngine(8, 512)) {
			RunningCall<Boolean> caller = RunningCall.start(() -> {
				Thread.currentThread().interrupt();
				return interruptFlagAfterTheStopOf(engine, SMALL_CODE);
			});

			assertTrue(caller.result(), "the interrupt flag of the caller");
			assertInstanceOf(PREPARED, engine.prepare(SMALL_CODE, List.of(), LIMITS, aLongWait()),
					"the preparation after the interrupt");
		}
	}

	/** The first script of a process is slow, because the JVM loads the sandbox. So a small one comes before the test. */
	private static QuickJsScriptEngine warmEngine(int processors, long memoryMb) {
		QuickJsScriptEngine engine = new QuickJsScriptEngine(processors, memoryMb * MB);
		assertInstanceOf(PREPARED, engine.prepare(SMALL_CODE, List.of(), LIMITS, aLongWait()));
		return engine;
	}

	/** A wait that no script here needs in full. */
	private static WaitBudget aLongWait() {
		return new WaitBudget(Duration.ofSeconds(30));
	}

	private static ScriptPreparation prepare(String code, String... inputs) {
		return ENGINE.prepare(code, Stream.of(inputs).map(InputName::new).toList(), LIMITS, aLongWait());
	}

	/**
	 * Prepares the code on the current thread, which the test interrupts.
	 *
	 * @return the interrupt flag of the thread after the exception
	 */
	private static boolean interruptFlagAfterTheStopOf(QuickJsScriptEngine engine, String code) {
		CancellationException stopped = assertThrowsExactly(CancellationException.class,
				() -> engine.prepare(code, List.of(), LIMITS, aLongWait()));
		assertNull(stopped.getCause(), "the cause, which can hold a part of the code");
		return Thread.currentThread().isInterrupted();
	}

}
