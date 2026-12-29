package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.inputsOf;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The script engine with QuickJS reads the stop of a workflow run directly before it starts a script of this run:
 * <ul>
 * <li>A script that waits for its memory or for a thread at the stop does not start. The call ends with a
 * {@link CancellationException} when the script would start, and the next script gets the memory and the thread.</li>
 * <li>A script that started before the stop comes to its end and gives its result.</li>
 * </ul>
 * All scripts of the process have 128 MB together. Code without an end has a time limit of 30 seconds, and a test waits 10
 * seconds for the end of a call. So a call that starts this code does not end in time.
 */
@Timeout(60)
class QuickJsStopTest {

	private static final String SMALL_CODE = "return 5;";

	private static final String ENDLESS_CODE = "while (true) { }";

	private static final ScriptOutcome FIVE = new ScriptOutcome.Returned("5");

	private static final long PROCESS_BYTES = 1024L * 1024 * 1024;

	private static final int ALL_MB = 128;

	private final AtomicBoolean stopped = new AtomicBoolean();

	/**
	 * The script of another run has all the memory in a process with 8 processors, and the only thread in a process with 1
	 * processor. The question for its inputs holds it open, because it comes when the script has both.
	 */
	@ParameterizedTest(name = "{2} is not free")
	@CsvSource({ "8, 128, the memory", "1, 32, the thread" })
	void runStartsNoScriptAndGivesItsPlaceToTheNextOneWhenTheStopComesDuringTheWait(int processors, int memoryMb,
			String missing) throws Exception {
		StopPoint holdsThePlace = new StopPoint();
		try (QuickJsScriptEngine engine = warmProcessWith(processors)) {
			PreparedScript small = prepared(engine, SMALL_CODE, memoryMb);
			PreparedScript endless = prepared(engine, ENDLESS_CODE, memoryMb);
			RunningCall<ScriptOutcome> other = RunningCall.start(() -> engine.run(small, UTC, _ -> {
				holdsThePlace.run();
				return Optional.of("{}");
			}, () -> false)).untilItWaits();
			holdsThePlace.awaitTheThread();
			RunningCall<ScriptOutcome> waiting = RunningCall
				.start(() -> engine.run(endless, UTC, inputsOf("{}"), stopped::get))
				.untilItWaits();

			stopped.set(true);
			holdsThePlace.letItGoOn();

			assertEquals(CancellationException.class, waiting.failure().getClass());
			assertEquals(FIVE, other.result(), "the script of the other run");
			PreparedScript next = prepared(engine, SMALL_CODE, ALL_MB);
			assertEquals(FIVE, engine.run(next, UTC, inputsOf("{}"), () -> false), "the next script with all the memory");
		}
	}

	/** The thread of a node reports the end of the node after this call, and an interrupt flag would stop the report. */
	@Test
	void runThrowsCancellationExceptionAndLeavesNoInterruptWhenTheRunStoppedBeforeTheCall() {
		try (QuickJsScriptEngine engine = warmProcessWith(8)) {
			PreparedScript endless = prepared(engine, ENDLESS_CODE, 32);
			stopped.set(true);

			assertThrows(CancellationException.class,
					() -> engine.run(endless, UTC, inputsOf("{}"), stopped::get));

			assertFalse(Thread.currentThread().isInterrupted(), "the interrupt flag after the call");
		}
	}

	/** The script has its memory and its thread, and the stop comes while the caller writes the values of its inputs. */
	@Test
	void runStartsNoScriptWhenTheStopComesDuringTheWriteOfItsInputs() {
		try (QuickJsScriptEngine engine = warmProcessWith(8)) {
			PreparedScript endless = prepared(engine, ENDLESS_CODE, 32);

			RunningCall<ScriptOutcome> call = RunningCall.start(() -> engine.run(endless, UTC, _ -> {
				stopped.set(true);
				return Optional.of("{}");
			}, stopped::get));

			assertEquals(CancellationException.class, call.failure().getClass());
		}
	}

	/**
	 * The stop point comes after the engine read the stop, so a script thread that is late still starts its script. The
	 * script works for 4 seconds, and the stop comes after 1 second: the other 3 seconds are for a busy computer.
	 */
	@Test
	void runGivesTheResultWhenTheStopComesDuringTheScript() throws Exception {
		StopPoint start = new StopPoint();
		try (QuickJsScriptEngine engine = warmProcessWith(8)) {
			PreparedScript slow = prepared(engine, """
					const end = Date.now() + 4000;
					while (Date.now() < end) { }
					return 5;""", 32);
			RunningCall<ScriptOutcome> open = RunningCall.start(() -> engine.run(slow, UTC, inputsOf("{}"), () -> {
				boolean stop = stopped.get();
				start.run();
				return stop;
			})).untilItWaits();
			start.awaitTheThread();
			start.letItGoOn();
			assertTrue(open.staysOpenFor(Duration.ofSeconds(1)), "the script ended before the stop");

			stopped.set(true);

			assertEquals(FIVE, open.result());
		}
	}

	/** The first script of a process is slow, because the JVM loads the sandbox. So a small one comes before the test. */
	private static QuickJsScriptEngine warmProcessWith(int processors) {
		QuickJsScriptEngine engine = new QuickJsScriptEngine(processors, PROCESS_BYTES);
		prepared(engine, SMALL_CODE, 32);
		return engine;
	}

	/** @return the script without inputs and with a time limit of 30 seconds */
	private static PreparedScript prepared(QuickJsScriptEngine engine, String code, int memoryMb) {
		ScriptPreparation preparation = engine.prepare(code, List.of(), new ScriptLimits(30, memoryMb),
				new WaitBudget(Duration.ofSeconds(30)));
		return assertInstanceOf(ScriptPreparation.Prepared.class, preparation).script();
	}

}
