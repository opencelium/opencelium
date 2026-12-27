package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.inputsOf;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A script above a limit of its run gives {@link ScriptOutcome.AboveLimit} with this limit and its value:
 * <ul>
 * <li>Code without an end gives the time in seconds. The code cannot catch this end, and it cannot make another failure
 * from it.</li>
 * <li>Code that fills its memory gives the memory in MB. QuickJS shows the missing memory in different ways, for example as
 * an error, as the thrown value {@code null} or as the end of the sandbox. The inputs and the result need this memory
 * too.</li>
 * <li>When the process has less memory for its scripts than the run permits, the limit is the one of the process, and its
 * value is the memory that the script had. 1 script can always have 32 MB.</li>
 * <li>A script above a limit does not stop another script, and the next script runs correctly.</li>
 * </ul>
 * {@link QuickJsMemoryTest} has the memory that the scripts share, and {@link QuickJsFailureTest} has the errors of the code.
 */
@Timeout(60)
class QuickJsRunLimitsTest {

	private static final String SMALL_CODE = "return 5;";

	private static final ScriptOutcome FIVE = new ScriptOutcome.Returned("5");

	private static final String ENDLESS_CODE = "while (true) { }";

	private static final String FILLS_ITS_MEMORY = """
			const parts = [];
			while (true) { parts.push(new Uint8Array(1_000_000)); }""";

	/** An eighth of its memory is 256 MB. The first script of a process is slow, so a small one comes before the tests. */
	@AutoClose
	private static final QuickJsScriptEngine ENGINE = warmProcessWith(2048);

	/** Each argument: the place of the work without an end, and the code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithoutAnEnd")
	void runGivesTheTimeLimitAndRunsTheNextScriptWhenTheCodeHasNoEnd(String place, String code) {
		assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, 1), run(ENGINE, code, 1, 64));
		assertEquals(FIVE, run(ENGINE, SMALL_CODE, 1, 64));
	}

	static Stream<Arguments> codesWithoutAnEnd() {
		return Stream.of(arguments("a loop", ENDLESS_CODE),
				arguments("a pattern", "return /(a+)+$/.test('a'.repeat(40) + 'b');"),
				arguments("a function of a list", "return new Array(4294967295).join('');"),
				arguments("a try with a catch", "try { while (true) { } } catch { return 5; }"),
				arguments("a try with a finally", "try { while (true) { } } finally { return 5; }"),
				arguments("a try with another error", "try { while (true) { } } catch { throw new TypeError('closed'); }"),
				arguments("the JSON form of the result", "return { toJSON() { while (true) { } } };"),
				arguments("the name of an error", """
						const failure = new Error('closed');
						Object.defineProperty(failure, 'name', { get() { while (true) { } } });
						throw failure;"""));
	}

	/** The upper limit has 2 seconds more for a slow computer. */
	@Test
	void runGivesTheTimeLimitAfterTheTimeOfTheRunWhenTheCodeHasNoEnd() {
		PreparedScript script = prepared(ENGINE, ENDLESS_CODE, 2, 64);
		long start = System.nanoTime();

		ScriptOutcome outcome = ENGINE.run(script, UTC, inputsOf("{}"), () -> false);

		Duration time = Duration.ofNanos(System.nanoTime() - start);
		assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, 2), outcome);
		assertTrue(time.toMillis() >= 1_900 && time.toMillis() <= 4_000, "the time of the script is " + time);
	}

	/** Each argument: what fills the memory, and the code. The time limit is far above the time of each code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesThatFillTheMemory")
	void runGivesTheMemoryLimitAndRunsTheNextScriptWhenTheCodeFillsItsMemory(String content, String code) {
		assertEquals(new ScriptOutcome.AboveLimit(Limit.MEMORY, 32), run(ENGINE, code, 30, 32));
		assertEquals(FIVE, run(ENGINE, SMALL_CODE, 30, 32));
	}

	static Stream<Arguments> codesThatFillTheMemory() {
		return Stream.of(arguments("bytes", FILLS_ITS_MEMORY),
				arguments("texts", "const texts = [];\nwhile (true) { texts.push('x'.repeat(1000) + texts.length); }"),
				arguments("objects", "const tickets = [];\nwhile (true) { tickets.push({ id: tickets.length }); }"),
				arguments("the entries of a map", "const tickets = new Map();\nwhile (true) { tickets.set(tickets.size, {}); }"),
				arguments("functions", "const calls = [];\nwhile (true) { calls.push(() => calls); }"),
				arguments("objects that stay after the end of the code",
						"globalThis.kept = [];\nwhile (true) { kept.push([]); }"),
				arguments("1 large text", "return 'x'.repeat(500_000_000).length;"),
				arguments("1 large list", "return new Array(100_000_000).fill(5).length;"),
				arguments("the text of a replacement", "return 'x'.repeat(10_000_000).replace(/x/g, 'ticket').length;"),
				arguments("only the JSON text of the result", "return Array(60).fill('x'.repeat(1_000_000));"));
	}

	/** The text of the list has 6 MB, and its 2 million objects need far more memory than the 32 MB of the script. */
	@Test
	void runGivesTheMemoryLimitWhenOnlyTheInputsFillTheMemory() {
		PreparedScript script = prepared(ENGINE, "return tickets.length;", 30, 32, "tickets");

		ScriptOutcome outcome = ENGINE.run(script, UTC, inputsOf("{\"tickets\":[" + "{},".repeat(2_000_000) + "{}]}"),
				() -> false);

		assertEquals(new ScriptOutcome.AboveLimit(Limit.MEMORY, 32), outcome);
	}

	/** The code can catch the missing memory. Then only its own end counts, because it had its full limit. */
	@Test
	void runGivesTheMemoryLimitOnlyWhenTheMissingMemoryEndsTheCode() {
		PreparedScript script = prepared(ENGINE, """
				try {
				  const tickets = [];
				  while (true) { tickets.push({ id: tickets.length }); }
				} catch (failure) {
				  if (isTheEnd) { throw failure; }
				}
				return 5;""", 30, 32, "isTheEnd");

		assertEquals(new ScriptOutcome.AboveLimit(Limit.MEMORY, 32),
				ENGINE.run(script, UTC, inputsOf("{\"isTheEnd\":true}"), () -> false));
		assertEquals(FIVE, ENGINE.run(script, UTC, inputsOf("{\"isTheEnd\":false}"), () -> false));
	}

	/**
	 * All scripts together have an eighth of the memory of the process, but always 32 MB. This part is the limit only when it
	 * is smaller than the one of the run: a higher setting does not help then.
	 */
	@ParameterizedTest(name = "a run with {1} MB in a process with {0} MB")
	@CsvSource({ "2048, 128, MEMORY, 128", "1024, 128, MEMORY, 128", "512, 128, PROCESS_MEMORY, 64",
			"512, 1000, PROCESS_MEMORY, 64", "512, 64, MEMORY, 64", "100, 128, PROCESS_MEMORY, 32", "100, 32, MEMORY, 32" })
	void runGivesTheLimitOfTheProcessOnlyWhenItIsSmallerThanTheOneOfTheRun(int processMb, int limitMb, Limit limit,
			int value) {
		try (QuickJsScriptEngine engine = processWith(processMb)) {
			assertEquals(new ScriptOutcome.AboveLimit(limit, value), run(engine, FILLS_ITS_MEMORY, 30, limitMb));
		}
	}

	/** The 2 scripts have their memory and a thread at the same time. The first one needs 3 seconds. */
	@Test
	void runGivesTheResultOfAnotherScriptDuringTheWorkWithoutAnEndWhenBothHaveTheirMemory() throws Exception {
		PreparedScript small = prepared(ENGINE, SMALL_CODE, 1, 128);
		PreparedScript endless = prepared(ENGINE, ENDLESS_CODE, 3, 128);
		RunningCall<ScriptOutcome> first = RunningCall
			.start(() -> ENGINE.run(endless, UTC, inputsOf("{}"), () -> false))
			.untilItWaits();

		ScriptOutcome second = ENGINE.run(small, UTC, inputsOf("{}"), () -> false);

		assertFalse(first.hasEnded(), "the first script ended before the second one");
		assertEquals(FIVE, second);
		assertEquals(new ScriptOutcome.AboveLimit(Limit.TIME, 3), first.result());
	}

	/** Prepares and runs a code without inputs. */
	private static ScriptOutcome run(QuickJsScriptEngine engine, String code, int seconds, int memoryMb) {
		return engine.run(prepared(engine, code, seconds, memoryMb), UTC, inputsOf("{}"), () -> false);
	}

	private static PreparedScript prepared(QuickJsScriptEngine engine, String code, int seconds, int memoryMb,
			String... inputs) {
		ScriptPreparation preparation = engine.prepare(code, Stream.of(inputs).map(InputName::new).toList(),
				new ScriptLimits(seconds, memoryMb), new WaitBudget(Duration.ofSeconds(30)));
		return assertInstanceOf(ScriptPreparation.Prepared.class, preparation).script();
	}

	/** The process has 8 processors, so that only the memory can make a script wait. */
	private static QuickJsScriptEngine processWith(long memoryMb) {
		return new QuickJsScriptEngine(8, memoryMb * 1024 * 1024);
	}

	private static QuickJsScriptEngine warmProcessWith(long memoryMb) {
		QuickJsScriptEngine engine = processWith(memoryMb);
		prepared(engine, SMALL_CODE, 30, 32);
		return engine;
	}

}
