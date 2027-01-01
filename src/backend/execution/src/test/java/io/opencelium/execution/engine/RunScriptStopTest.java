package io.opencelium.execution.engine;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.intake.RunExecution;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.intake.RunPreparation;
import io.opencelium.execution.engine.intake.UsedRunTimes;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Run;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.LargeCalculation;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The stop procedure of a run with a script:
 * <ul>
 * <li>No script starts after the stop: not a script that waits for the script engine, not the next script of a node with an
 * open one, and not a script whose inputs still wait for their calculation. This applies to each reason of the stop.</li>
 * <li>An open script comes to its end, and the run ends only after it.</li>
 * <li>A script node gets its usual result from an open script. It is stopped when its script did not start.</li>
 * <li>Each other node with a script is stopped, also after the result of the script. It sends no request, and an IF selects
 * no branch. A result that a condition refuses is then no error.</li>
 * <li>A script that ends with an error or gives no value after the stop fails its node at each place, and the run has the
 * error.</li>
 * <li>A script that did not start is work that the stop prevented, so it gives the run the end state of the stop.</li>
 * </ul>
 * A fake script engine holds a script before its start or after it, and it reads no JavaScript. No server listens at the
 * address of the nodes, so a node that sends a request is failed with {@code no-connection}.
 */
@Timeout(60)
class RunScriptStopTest {

	private static final String OPEN_CODE = "return 'open';";

	private static final String WAITING_CODE = "return 'waiting';";

	private static final String URL = "http://127.0.0.1:1/objects";

	private static final String TEXT_RESULT = "\"" + URL + "\"";

	private static final String NODE = NodeFixture.getOf(URL);

	private static final RunEndReport STOPPED = new RunEndReport(RUN, RunEndState.STOPPED, List.of(), List.of());

	/** 1 hour before the latest start time of the run. */
	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	/** The run started at 02:00:00, and its longest run time is 24 hours. */
	private static final Instant AFTER_THE_LONGEST_RUN_TIME = Instant.parse("2030-01-03T02:00:01Z");

	/** The calculations of a process with this heap share 100 MB, and 1 calculation can have most of it. */
	private static final long HEAP = 400L * MB;

	private static final long LONGEST_WAIT_SECONDS = 10;

	/** In real time. A run that does not wait for its open script ends in some milliseconds. */
	private static final Duration LOOK_AT_AN_OPEN_RUN = Duration.ofMillis(500);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final MovedClock clock = new MovedClock(START);

	/** The thread of the run, and the thread of each branch. */
	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	private RunIntake intake;

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** The nodes of the 2 branches have a script at the same place. The open script ends before the other one can start. */
	@ParameterizedTest(name = "in {0}: the node with the open script is {1}")
	@CsvSource({ "a script node, done", "a body, stopped", "a URL, stopped", "a condition, stopped" })
	void stopLetsTheOpenScriptEndAndStartsNoWaitingScriptWhenBothAreAtThisPlace(String place,
			String stateOfTheOpenNode) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("a condition".equals(place) ? "true" : TEXT_RESULT);
		StopPoint open = engine.holdOpen(OPEN_CODE);
		StopPoint waiting = engine.holdBeforeTheStart(WAITING_CODE);
		start(WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(entryOf(place, "open_1")), List.of(entryOf(place, "waiting_1")))), new Step("notify_1"))
			.withNode("open_1", nodeWith(place, OPEN_CODE))
			.withNode("waiting_1", nodeWith(place, WAITING_CODE))
			.withNode("notify_1", NODE), engine);
		open.awaitTheThread();
		waiting.awaitTheThread();

		intake.stop(RUN);

		assertTheRunStaysOpen();
		open.letItGoOn();
		awaitTheStep("node-ended open_1 " + stateOfTheOpenNode + " null");
		waiting.letItGoOn();
		awaitTheEnd();
		assertEquals(List.of(OPEN_CODE), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("open_1 " + stateOfTheOpenNode + " null", "waiting_1 stopped null");
		assertEquals(STOPPED, singleEnd());
	}

	/** The URL, a header and 2 values of the body have the same code, so it has no effect which script starts first. */
	@Test
	void stopStartsNoOtherScriptOfTheNodeWhenItComesDuringTheFirstOne() {
		String script = scriptOf(OPEN_CODE);
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning(TEXT_RESULT);
		StopPoint open = engine.holdOpen(OPEN_CODE);
		start(WorkflowFixture.withOrder(new Step("createCI_1"))
			.withNode("createCI_1", "{ \"type\": \"request\", \"method\": \"POST\", \"url\": " + script
					+ ", \"request\": { \"header\": { \"X-Link\": " + script + " }, \"body\": [ " + script + ", " + script
					+ " ] } }"),
				engine);
		open.awaitTheThread();

		intake.stop(RUN);

		assertTheRunStaysOpen();
		open.letItGoOn();
		awaitTheEnd();
		assertEquals(List.of(OPEN_CODE), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("createCI_1 stopped null");
		assertEquals(STOPPED, singleEnd());
	}

	/** No entry comes after the node, so only the script shows that the stop prevented something. */
	@Test
	void stopGivesAStoppedRunWhenTheWaitingScriptIsInTheLastEntry() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning(TEXT_RESULT);
		StopPoint waiting = engine.holdBeforeTheStart(WAITING_CODE);
		start(aScriptNodeThatWaits(), engine);
		waiting.awaitTheThread();

		intake.stop(RUN);
		waiting.letItGoOn();
		awaitTheEnd();

		assertEquals(List.of(), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("script_1 stopped null");
		assertEquals(STOPPED, singleEnd());
	}

	/** The error of the open script comes after the stop, so the stop stays the reason of the end state. */
	@Test
	void stopGivesStoppedWithTheErrorWhenTheOpenScriptOfAScriptNodeFailsAfterTheStop() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));
		StopPoint open = engine.holdOpen(OPEN_CODE);
		StopPoint waiting = engine.holdBeforeTheStart(WAITING_CODE);
		start(anOpenAndAWaitingScriptNode(), engine);
		open.awaitTheThread();
		waiting.awaitTheThread();

		intake.stop(RUN);
		open.letItGoOn();
		awaitTheStep("node-ended open_1 failed null");
		waiting.letItGoOn();
		awaitTheEnd();

		assertEquals(List.of(OPEN_CODE), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("open_1 failed null", "waiting_1 stopped null");
		assertEquals(RunEndState.STOPPED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1 script-failed");
	}

	/** The 2 values of a body have the same code, so only the number of the runs shows that the second script did not start. */
	@ParameterizedTest(name = "in {0}")
	@CsvSource({ "a body, request/body/link", "2 values of a body, request/body/0", "a URL, url", "a condition, condition" })
	void stopGivesStoppedWithTheErrorWhenTheOpenScriptAtThisPlaceFailsBeforeALaterEntry(String place, String field) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));
		StopPoint open = engine.holdOpen(OPEN_CODE);
		start(WorkflowFixture.withOrder(entryOf(place, "open_1"), new Step("notify_1"))
			.withNode("open_1", nodeWith(place, OPEN_CODE))
			.withNode("notify_1", NODE), engine);
		open.awaitTheThread();

		intake.stop(RUN);
		open.letItGoOn();
		awaitTheEnd();

		assertEquals(List.of(OPEN_CODE), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("open_1 failed null");
		assertEquals(RunEndState.STOPPED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1/" + field + "/$oc_script script-failed");
	}

	/** The stop prevented nothing, so the run has the end state that it has without a stop. */
	@ParameterizedTest(name = "in {0}")
	@CsvSource({ "a body, request/body/link", "a URL, url", "a condition, condition" })
	void stopGivesFailedWithTheErrorWhenTheOpenScriptAtThisPlaceFailsInTheLastEntry(String place, String field) {
		stopDuringTheOpenScriptOfTheLastEntry(place,
				FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1)));

		assertNodes("open_1 failed null");
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1/" + field + "/$oc_script script-failed");
	}

	/** Without the stop, each of these results is an error of the condition. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "\"true\"", "null", "1", "[true]" })
	void stopGivesStoppedWithoutAnErrorWhenTheOpenScriptOfAConditionReturnsNoTruthValue(String result) {
		stopDuringTheOpenScriptOfTheLastEntry("a condition", FakeRunScriptEngine.returning(result));

		assertNodes("open_1 stopped null");
		assertEquals(STOPPED, singleEnd());
	}

	/** Code without a {@code return} gives no result that the stop could make unnecessary, so its mistake stays an error. */
	@ParameterizedTest(name = "in {0}")
	@CsvSource({ "a script node, ''", "a body, /request/body/link/$oc_script", "a URL, /url/$oc_script",
			"a condition, /condition/$oc_script" })
	void stopGivesFailedWithWrongResultWhenTheOpenScriptAtThisPlaceGivesNoValue(String place, String field) {
		stopDuringTheOpenScriptOfTheLastEntry(place, FakeRunScriptEngine.thatRuns(new ScriptOutcome.WrongResult()));

		assertNodes("open_1 failed null");
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1" + field + " wrong-result");
	}

	/**
	 * No entry comes after the node, so only its second script shows that the stop prevented something. This does not depend
	 * on its inputs, although the calculation of an input comes before the script.
	 */
	@ParameterizedTest(name = "the second script has the inputs {0}")
	@ValueSource(strings = { "{}", "{ \"isThere\": { \"$oc_expr\": \"{#global.limit} exists\" } }" })
	void stopGivesStoppedWithTheErrorWhenItPreventsAnotherScriptOfTheLastEntry(String inputs) {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));
		StopPoint open = engine.holdOpen(OPEN_CODE);
		start(WorkflowFixture.withOrder(new Step("open_1"))
			.withVariable("limit", 5)
			.withNode("open_1", postWithTheBody("[ " + scriptOf(OPEN_CODE) + ", " + scriptOf(WAITING_CODE, inputs) + " ]")),
				engine);
		open.awaitTheThread();

		intake.stop(RUN);
		open.letItGoOn();
		awaitTheEnd();

		assertEquals(List.of(OPEN_CODE), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("open_1 failed null");
		assertEquals(RunEndState.STOPPED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1/request/body/0/$oc_script script-failed");
	}

	/** After an error above a limit, the second script does not start without a stop too. So the stop prevented nothing. */
	@Test
	void stopGivesFailedWithTheErrorWhenAScriptAboveALimitAlreadyPreventsTheOtherScriptOfTheLastEntry() {
		FakeRunScriptEngine engine = FakeRunScriptEngine
			.thatRuns(new ScriptOutcome.AboveLimit(ScriptOutcome.Limit.TIME, 5));
		StopPoint open = engine.holdOpen(OPEN_CODE);
		start(WorkflowFixture.withOrder(new Step("open_1"))
			.withNode("open_1", nodeWith("2 values of a body", OPEN_CODE)), engine);
		open.awaitTheThread();

		intake.stop(RUN);
		open.letItGoOn();
		awaitTheEnd();

		assertNodes("open_1 failed null");
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1/request/body/0/$oc_script above-limit");
	}

	/**
	 * The engine reads this header before the query and the other headers, and the header gets its error only at its turn. The
	 * stop ends the calculation of the query before this turn.
	 */
	@Test
	void stopGivesTheErrorWhenTheOpenScriptOfTheHeaderContentTypeFails() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));
		StopPoint open = engine.holdOpen(OPEN_CODE);
		start(WorkflowFixture.withOrder(new Step("open_1"), new Step("notify_1"))
			.withVariable("limit", 5)
			.withNode("open_1",
					"{ \"type\": \"request\", \"method\": \"POST\", \"url\": " + TEXT_RESULT
							+ ", \"request\": { \"query\": { \"isThere\": { \"$oc_expr\": \"{#global.limit} exists\" } }"
							+ ", \"header\": { \"Content-Type\": " + scriptOf(OPEN_CODE) + " }, \"body\": \"5\" } }")
			.withNode("notify_1", NODE), engine);
		open.awaitTheThread();

		intake.stop(RUN);
		open.letItGoOn();
		awaitTheEnd();

		assertNodes("open_1 failed null");
		assertEquals(RunEndState.STOPPED, singleEnd().state());
		assertErrors(singleEnd().errors(),
				"open_1 /draft/nodes/open_1/request/header/Content-Type/$oc_script script-failed");
	}

	@Test
	void startStartsNoWaitingScriptWhenTheScriptOfAnotherBranchFails() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));
		StopPoint failing = engine.holdOpen(OPEN_CODE);
		StopPoint waiting = engine.holdBeforeTheStart(WAITING_CODE);
		start(anOpenAndAWaitingScriptNode(), engine);
		failing.awaitTheThread();
		waiting.awaitTheThread();

		failing.letItGoOn();
		awaitTheStep("node-ended open_1 failed null");
		waiting.letItGoOn();
		awaitTheEnd();

		assertEquals(List.of(OPEN_CODE), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("open_1 failed null", "waiting_1 stopped null");
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertErrors(singleEnd().errors(), "open_1 /draft/nodes/open_1 script-failed");
	}

	@Test
	void startStartsNoWaitingScriptAndGivesRunTooLongWhenTheLongestRunTimeEndsDuringTheWait() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning(TEXT_RESULT);
		StopPoint waiting = engine.holdBeforeTheStart(WAITING_CODE);
		start(aScriptNodeThatWaits(), engine);
		waiting.awaitTheThread();

		clock.moveTo(AFTER_THE_LONGEST_RUN_TIME);
		waiting.letItGoOn();
		awaitTheEnd();

		assertEquals(List.of(), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("script_1 stopped null");
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertErrors(singleEnd().errors(), "null null run-too-long");
	}

	/**
	 * The input of each script is an expression with a large value. A calculation of another run has the memory, and it keeps
	 * the memory until the end of this run.
	 */
	@Test
	void stopEndsTheCalculationOfEachInputAndStartsNoScriptWhenTheInputsWaitForMemory() throws Exception {
		Calculation calculation = new Calculation(System::nanoTime, HEAP);
		LargeCalculation other = LargeCalculation.start(calculation, 70, CalculationFixture.DEFAULT_LIMITS)
			.untilItHasMemory();
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("true");
		String inputs = "{ \"isThere\": { \"$oc_expr\": \"{#global.large} exists\" } }";
		String script = scriptOf(OPEN_CODE, inputs);
		start(WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(new Script("script_1")), List.of(new Step("createCI_1")),
							List.of(new If("if_1", List.of(), List.of())))))
			.withVariable("large", LargeCalculation.valueOfMb(2))
			.withNode("script_1",
					"{ \"type\": \"script\", \"code\": " + jsonOf(OPEN_CODE) + ", \"inputs\": " + inputs + " }")
			.withNode("createCI_1", postWithTheBody(script))
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": " + script + " }"), engine, calculation);
		until(() -> startedNodes().size() == 3 && eachThreadWaits(4), "each branch waits for memory");

		intake.stop(RUN);

		awaitTheEnd();
		assertEquals(List.of(), codesOfTheStartedScripts(engine), "the scripts that started");
		assertNodes("createCI_1 stopped null", "if_1 stopped null", "script_1 stopped null");
		assertEquals(STOPPED, singleEnd());
		other.letItEnd();
	}

	private static WorkflowFixture aScriptNodeThatWaits() {
		return WorkflowFixture.withOrder(new Script("script_1"))
			.withNode("script_1", nodeWith("a script node", WAITING_CODE));
	}

	/** 2 branches with 1 script node each, and no later entry. */
	private static WorkflowFixture anOpenAndAWaitingScriptNode() {
		return WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(new Script("open_1")), List.of(new Script("waiting_1")))))
			.withNode("open_1", nodeWith("a script node", OPEN_CODE))
			.withNode("waiting_1", nodeWith("a script node", WAITING_CODE));
	}

	/** @return the entry of a node that can have a script at this place; an IF has 1 node in its branch {@code then} */
	private static OrderEntry entryOf(String place, String alias) {
		return switch (place) {
			case "a script node" -> new Script(alias);
			case "a condition" -> new If(alias, List.of(new Step("then_of_" + alias)), List.of());
			default -> new Step(alias);
		};
	}

	/** @return the JSON object of a node that has this script only at this place */
	private static String nodeWith(String place, String code) {
		return switch (place) {
			case "a script node" -> "{ \"type\": \"script\", \"code\": " + jsonOf(code) + " }";
			case "a body" -> postWithTheBody("{ \"link\": " + scriptOf(code) + " }");
			case "2 values of a body" -> postWithTheBody("[ " + scriptOf(code) + ", " + scriptOf(code) + " ]");
			case "a URL" -> "{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + scriptOf(code) + " }";
			case "a condition" -> "{ \"type\": \"if\", \"condition\": " + scriptOf(code) + " }";
			default -> throw new IllegalArgumentException("No script is at " + place + ".");
		};
	}

	private static String postWithTheBody(String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": " + TEXT_RESULT + ", \"request\": { \"body\": "
				+ body + " } }";
	}

	private void start(WorkflowFixture workflow, FakeRunScriptEngine engine) {
		start(workflow, engine, CalculationFixture.calculation());
	}

	/** Starts the run and does not wait for its end. Each thread ends with the JVM, so an open run does not hold the build. */
	private void start(WorkflowFixture workflow, FakeRunScriptEngine engine, Calculation calculation) {
		intake = new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS, calculation), Optional.of(engine)),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS, calculation), EVALUATION_THREADS, calculation,
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				work -> {
					Thread thread = Thread.ofPlatform().daemon().unstarted(work);
					threads.add(thread);
					return thread;
				});
		intake.start(core.seal(workflow.jobMessage()));
	}

	private void stopDuringTheOpenScriptOfTheLastEntry(String place, FakeRunScriptEngine engine) {
		StopPoint open = engine.holdOpen(OPEN_CODE);
		start(WorkflowFixture.withOrder(entryOf(place, "open_1")).withNode("open_1", nodeWith(place, OPEN_CODE)), engine);
		open.awaitTheThread();

		intake.stop(RUN);
		open.letItGoOn();
		awaitTheEnd();
	}

	private static List<String> codesOfTheStartedScripts(FakeRunScriptEngine engine) {
		return engine.runs().stream().map(Run::code).toList();
	}

	/** The end of the run must wait for the open script, so the run has no end during this look. */
	private void assertTheRunStaysOpen() {
		long start = System.nanoTime();
		while (System.nanoTime() - start < LOOK_AT_AN_OPEN_RUN.toNanos()) {
			assertEquals(List.of(), reports.ended(), "the end of the run while a script is open");
			Thread.onSpinWait();
		}
	}

	/**
	 * Asserts that only these nodes started, without a look at the Parallel. The branches report at the same time, so the
	 * order has no effect.
	 *
	 * @param ends the alias, the state, the status code and possibly the branch of each node, sorted by the alias
	 */
	private void assertNodes(String... ends) {
		assertEquals(List.of(ends), stepsWith("node-ended "), "the ends of the nodes");
		assertEquals(Stream.of(ends).map(end -> end.substring(0, end.indexOf(' '))).toList(), startedNodes(),
				"the nodes that started");
	}

	private List<String> startedNodes() {
		return stepsWith("node-started ");
	}

	/** @return the rest of each step with this start, sorted and without the steps of the Parallel */
	private List<String> stepsWith(String start) {
		return reports.steps()
			.stream()
			.filter(step -> step.startsWith(start) && !step.startsWith(start + "parallel_1"))
			.map(step -> step.substring(start.length()))
			.sorted()
			.toList();
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

	private void awaitTheStep(String step) {
		until(() -> reports.steps().contains(step), step);
	}

	private void awaitTheEnd() {
		until(() -> !reports.ended().isEmpty(), "the end of the run");
	}

	/** @return {@code true} when the run has this number of threads, and each of them waits for another thread */
	private boolean eachThreadWaits(int number) {
		return threads.size() == number && threads.stream()
			.map(Thread::getState)
			.allMatch(state -> state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING);
	}

	/** Returns when the condition is true. After 10 seconds, the test fails with the reports until then. */
	private void until(BooleanSupplier condition, String description) {
		long start = System.nanoTime();
		while (!condition.getAsBoolean()) {
			assertFalse(System.nanoTime() - start > TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					() -> "not in time: " + description + ". The reports: " + reports.steps() + ", the end: "
							+ reports.ended().stream().map(RunScriptStopTest::textOf).toList());
			Thread.onSpinWait();
		}
	}

	private static String textOf(RunEndReport end) {
		return end.state() + " " + end.errors().stream().map(ReportedError::code).toList();
	}

}
