package io.opencelium.execution.script;

import java.time.Duration;
import java.util.AbstractList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Preparation;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Run;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.textOfListsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The script runner gives a code its inputs as 1 JSON object, and it gives back the result as a correct JSON text:
 * <ul>
 * <li>JavaScript changes the last digits of a number above 9007199254740991 or below -9007199254740991. So the code gets
 * such a number as a text with each digit and without an exponent, also in a list or in an object. Each other value stays as
 * it is.</li>
 * <li>Code can change the objects of JavaScript that write the result. So a text of the script engine that is no JSON is a
 * failed script.</li>
 * <li>The script engine gives a limit for the text of the inputs. Inputs above it are a failed script, and the script runner
 * writes no more than this text.</li>
 * <li>A run keeps 5 MB of prepared scripts or less. The script engine prepares such a script 1 time, and it prepares each
 * other script again before each use. Such a preparation waits for the script engine without a practical limit, as the run
 * of a script does. When it gives no script, the script failed.</li>
 * <li>The branches of a run use 1 script runner, and their scripts run at the same time.</li>
 * </ul>
 * A fake script engine records what it gets, and it reads no JavaScript.
 */
class ScriptRunnerTest {

	private static final String CODE = "return id;";

	private static final ScriptLimits LIMITS = new ScriptLimits(5, 128);

	private static final long MB = 1024 * 1024;

	private static final ScriptOutcome FIVE = new ScriptOutcome.Returned("5");

	/** Each argument: the number in the input, and the JSON value that the code gets. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '\'', value = { "0, 0", "0.25, 0.25", "9007199254740990, 9007199254740990",
			"9007199254740991, 9007199254740991", "-9007199254740991, -9007199254740991",
			"9007199254740992, \"9007199254740992\"", "-9007199254740992, \"-9007199254740992\"",
			"9007199254740993, \"9007199254740993\"", "-9007199254740993, \"-9007199254740993\"",
			"9007199254740991.5, \"9007199254740991.5\"", "1e20, \"100000000000000000000\"",
			"-1.5E+20, \"-150000000000000000000\"" })
	void runGivesTheCodeANumberAsATextOnlyWhenJavaScriptWouldChangeItsLastDigits(String number, String expected) {
		assertEquals(valueOf("{ \"id\": " + expected + " }"), inputsOfTheCode(Map.of("id", valueOf(number))));
	}

	/** A field name is always a text, so it stays the same. */
	@Test
	void runGivesTheCodeEachLargeNumberAsATextWhenItIsInAListOrInAnObject() {
		Object tickets = valueOf("""
				[ 1, 9007199254740993,
				  { "id": -9007199254740993, "9007199254740993": 2, "ids": [ [ 9007199254740992 ], 9007199254740991 ] } ]""");

		assertEquals(valueOf("""
				{ "tickets": [ 1, "9007199254740993",
				  { "id": "-9007199254740993", "9007199254740993": 2,
				    "ids": [ [ "9007199254740992" ], 9007199254740991 ] } ] }"""), inputsOfTheCode(Map.of("tickets", tickets)));
	}

	@Test
	void runGivesTheCodeEachDigitWhenANumberHas1000Digits() {
		String digits = "1234567890".repeat(100);

		assertEquals(Map.of("id", digits), inputsOfTheCode(Map.of("id", valueOf(digits))));
	}

	@Test
	void runGivesTheCodeEachOtherValueWithItsJsonTypeWhenTheInputsHaveEachType() {
		String values = """
				{ "title": "Grüße \\"€\\" \\n </script> \\u2028", "id": "9007199254740993", "open": true, "count": 3,
				  "tickets": [ { "id": 1 }, null, [] ], "team": {}, "nothing": null }""";

		assertEquals(valueOf(values), inputsOfTheCode(inputs(values)));
	}

	@Test
	void runGivesTheCodeAnEmptyObjectWhenTheScriptHasNoInput() {
		assertEquals(Map.of(), inputsOfTheCode(Map.of()));
	}

	/** The limits of a body apply only when a node reads the result, also the one of 1,000 levels. */
	@ParameterizedTest(name = "{index}")
	@MethodSource("results")
	void runGivesTheTextOfTheScriptEngineWhenItIsJson(String json) {
		assertEquals(new ScriptOutcome.Returned(json), runOf(new ScriptOutcome.Returned(json)));
	}

	static List<String> results() {
		return List.of("{\"open\":3,\"ids\":[1,2]}", "[]", "\"Grüße {token} {#getTickets_1.rs.body}\"", "5", "1e+21", "false",
				"null", textOfListsInEachOther(1001));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", " ", HIDDEN, "undefined", "NaN", "{\"open\":", "{\"open\":NaN}", "{open:3}", "5 6",
			"[1,2]]", "'open'" })
	void runGivesFailedWhenTheTextOfTheScriptEngineIsNoJson(String text) {
		assertEquals(new ScriptOutcome.Failed(), runOf(new ScriptOutcome.Returned(text)));
	}

	@Test
	void runGivesFailedWhenTheScriptFailed() {
		assertEquals(new ScriptOutcome.Failed(), runOf(new ScriptOutcome.Failed()));
	}

	/** A log line shows a record, and the result can be a credential. */
	@Test
	void toStringShowsNoPartOfTheResultWhenTheScriptReturnedAText() {
		String text = new ScriptOutcome.Returned("\"" + HIDDEN + "\"").toString();

		assertFalse(text.contains(HIDDEN), text);
	}

	/** Without a free thread, the code has no error, and the caller knows its latest start time itself. */
	@ParameterizedTest
	@MethodSource("preparationsWithoutAScript")
	void prepareGivesTheResultOfTheScriptEngineWhenTheCodeCannotRun(ScriptPreparation result) {
		assertEquals(result, prepare(new ScriptRunner(FakeRunScriptEngine.thatGives(result), LIMITS), CODE));
	}

	static List<ScriptPreparation> preparationsWithoutAScript() {
		return List.of(new ScriptPreparation.Incorrect(3), new ScriptPreparation.Incorrect(null),
				new ScriptPreparation.AboveLimit(), new ScriptPreparation.NoFreeThread());
	}

	@Test
	void runUsesThePreparedScriptAgainWhenARunHasLessThan5MbOfThem() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE, 2 * MB);
		ScriptRunner scripts = new ScriptRunner(engine, LIMITS);
		prepare(scripts, "return 1;");
		prepare(scripts, "return 2;");

		List.of("return 1;", "return 2;", "return 1;").forEach(code -> scripts.run(code, inputs("{ \"id\": 5 }")));

		assertEquals(List.of(preparationOf("return 1;"), preparationOf("return 2;")), engine.preparations());
		assertEquals(List.of("return 1;", "return 2;", "return 1;"), engine.runs().stream().map(Run::code).toList());
	}

	@Test
	void runPreparesAScriptAgainBeforeEachUseWhenItNeedsMoreThan5Mb() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE, 6 * MB);
		ScriptRunner scripts = new ScriptRunner(engine, LIMITS);
		prepare(scripts, CODE);

		scripts.run(CODE, inputs("{ \"id\": 5 }"));
		scripts.run(CODE, inputs("{ \"id\": 6 }"));

		assertEquals(Collections.nCopies(3, preparationOf(CODE)), engine.preparations());
		assertEquals(2, engine.runs().size(), "the runs of the script");
	}

	/**
	 * A busy process must not make a correct script fail. So only the preparation before the run has the limit of its caller,
	 * and each later one can wait 1 day or longer. The script engine counts this time in nanoseconds.
	 */
	@Test
	void runCanWaitForTheScriptEngineWithoutAPracticalLimitWhenItPreparesAScriptAgain() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE, 6 * MB);
		ScriptRunner scripts = new ScriptRunner(engine, LIMITS);
		scripts.prepare(CODE, List.of(new InputName("id")), new WaitBudget(Duration.ofSeconds(7)));

		scripts.run(CODE, inputs("{ \"id\": 5 }"));
		scripts.run(CODE, inputs("{ \"id\": 6 }"));

		List<Duration> waits = engine.waits();
		assertEquals(3, waits.size(), "the preparations");
		assertEquals(Duration.ofSeconds(7), waits.getFirst());
		waits.subList(1, 3)
			.forEach(wait -> assertTrue(wait.toNanos() >= Duration.ofDays(1).toNanos(), "the longest wait is " + wait));
	}

	/** The first preparation was correct. The memory or the threads of the process can give a different result later. */
	@ParameterizedTest
	@MethodSource("laterPreparationsWithoutAScript")
	void runGivesFailedAndRunsNothingWhenTheSecondPreparationOfAScriptAbove5MbGivesNoScript(ScriptPreparation second) {
		Iterator<ScriptPreparation> results = List.of(FakeRunScriptEngine.prepared(CODE, 6 * MB), second).iterator();
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatGives(_ -> results.next());
		ScriptRunner scripts = new ScriptRunner(engine, LIMITS);
		prepare(scripts, CODE);

		assertEquals(new ScriptOutcome.Failed(), scripts.run(CODE, inputs("{ \"id\": 5 }")));

		assertEquals(List.of(), engine.runs());
	}

	static List<ScriptPreparation> laterPreparationsWithoutAScript() {
		return List.of(new ScriptPreparation.AboveLimit(), new ScriptPreparation.NoFreeThread());
	}

	/** The JSON object {@code {"id":5}} has 8 characters. */
	@ParameterizedTest(name = "{0} characters")
	@CsvSource({ "8, 1", "7, 0" })
	void runGivesTheInputsOnlyWhenTheyHaveNoMoreCharactersThanTheScriptEngineAccepts(long most, int runs) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE).withTheMostCharacters(most);

		ScriptOutcome outcome = new ScriptRunner(engine, LIMITS).run(CODE, inputs("{ \"id\": 5 }"));

		assertEquals(runs == 1 ? FIVE : new ScriptOutcome.Failed(), outcome);
		assertEquals(runs, engine.runs().size(), "the runs of the script");
	}

	/** Many references can read 1 large value. So the text of the inputs can be far larger than the memory of the process. */
	@Test
	void runReadsNoMoreOfTheInputsWhenTheirTextIsAboveTheLimit() {
		AtomicInteger reads = new AtomicInteger();
		String title = "x".repeat(1000);
		List<String> titles = new AbstractList<>() {

			@Override
			public String get(int index) {
				reads.incrementAndGet();
				return title;
			}

			@Override
			public int size() {
				return 100_000;
			}

		};
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE).withTheMostCharacters(100_000);

		assertEquals(new ScriptOutcome.Failed(), new ScriptRunner(engine, LIMITS).run(CODE, Map.of("id", titles)));

		assertTrue(reads.get() < 1000, "the titles that the script runner read: " + reads.get());
	}

	/** The script engine gives a result only when the 2 callers are in it at the same time. */
	@Test
	void runDoesNotWaitForTheScriptOfAnotherCallerWhen2BranchesUseTheScriptRunner() throws Exception {
		ScriptRunner scripts = new ScriptRunner(new EngineFor2Callers(), LIMITS);
		prepare(scripts, CODE);

		RunningCall<ScriptOutcome> first = RunningCall.start(() -> scripts.run(CODE, inputs("{ \"id\": 5 }")));
		RunningCall<ScriptOutcome> second = RunningCall.start(() -> scripts.run(CODE, inputs("{ \"id\": 6 }")));

		assertEquals(FIVE, first.result());
		assertEquals(FIVE, second.result());
	}

	/** Each script has 2 MB, so the run keeps 2 of the 3. */
	@Test
	void runPreparesOnly1ScriptAgainWhen3ScriptsNeedMoreThan5MbTogether() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE, 2 * MB);
		ScriptRunner scripts = new ScriptRunner(engine, LIMITS);
		List<String> codes = List.of("return 1;", "return 2;", "return 3;");
		codes.forEach(code -> prepare(scripts, code));

		codes.forEach(code -> scripts.run(code, inputs("{ \"id\": 5 }")));

		assertEquals(4, engine.preparations().size(), "the preparations");
		assertEquals(codes, engine.runs().stream().map(Run::code).toList());
	}

	/** @return the JSON object that the script engine gets for the inputs */
	private static Object inputsOfTheCode(Map<String, ?> inputs) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(FIVE);
		new ScriptRunner(engine, LIMITS).run(CODE, inputs);
		assertEquals(1, engine.runs().size(), "the runs of the script");
		return valueOf(engine.runs().getFirst().inputs());
	}

	/** @return the outcome of a run in which the script engine gives this outcome */
	private static ScriptOutcome runOf(ScriptOutcome ofTheScriptEngine) {
		return new ScriptRunner(FakeRunScriptEngine.thatRuns(ofTheScriptEngine), LIMITS).run(CODE, inputs("{ \"id\": 5 }"));
	}

	private static ScriptPreparation prepare(ScriptRunner scripts, String code) {
		return scripts.prepare(code, List.of(new InputName("id")), new WaitBudget(Duration.ofSeconds(30)));
	}

	private static Preparation preparationOf(String code) {
		return new Preparation(code, List.of("id"), LIMITS);
	}

	/** @return the value of each input by its name, in the order of the JSON object */
	private static Map<String, Object> inputs(String json) {
		Map<String, Object> inputs = new LinkedHashMap<>();
		((Map<?, ?>) valueOf(json)).forEach((name, value) -> inputs.put((String) name, value));
		return inputs;
	}

	/** A script engine whose run waits until 2 callers are in it. A caller that is alone for 5 seconds gets an exception. */
	private static final class EngineFor2Callers implements RunScriptEngine {

		private final CyclicBarrier callers = new CyclicBarrier(2);

		@Override
		public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait) {
			return FakeRunScriptEngine.prepared(code);
		}

		@Override
		public ScriptOutcome run(PreparedScript script, LongFunction<Optional<String>> inputs) {
			try {
				callers.await(5, TimeUnit.SECONDS);
				return FIVE;
			}
			catch (InterruptedException | BrokenBarrierException | TimeoutException ex) {
				throw new IllegalStateException("The second caller did not come into the script engine.", ex);
			}
		}

	}

}
