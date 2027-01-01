package io.opencelium.execution.engine.intake;

import java.time.InstantSource;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.AN_HOUR_BEFORE;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class RunLoopScriptTest {

	private static final String ITEMS_CODE = "return tickets;";

	private static final String OTHER_ITEMS_CODE = "return ports;";

	private static final String BODY_CODE = "return item;";

	private static final RunEndReport COMPLETED = new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of());

	private static final RunEndReport STOPPED = new RunEndReport(RUN, RunEndState.STOPPED, List.of(), List.of());

	private static final int LONGEST_WAIT_SECONDS = 10;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void startRunsTheScriptOneTimeAndExecutes1RoundForEachElementWhenAScriptGivesTheItems() throws Exception {
		FakeRunScriptEngine engine = returningInTurn("{\"tickets\":[7,8,9]}", "[{\"id\":7},null,\"Printer\"]", "\"CI 1\"",
				"\"CI 2\"", "\"CI 3\"", "5");

		start(WorkflowFixture
			.withOrder(new Script("script_1"), new Loop("loop_1", List.of(new Script("script_2"))), new Script("script_3"))
			.withVariable("limit", 5)
			.withNode("loop_1", aLoop(scriptOf(ITEMS_CODE,
					"{ \"tickets\": \"{#script_1.result.$.tickets}\", \"limit\": \"{#global.limit}\" }")))
			.withNode("script_2", aScript("{ \"item\": \"{#loop_1.item.$}\", \"round\": \"{#loop_1.index}\" }"))
			.withNode("script_3", aScript("{ \"cis\": \"{#script_2[*].result}\" }")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{}", "{\"tickets\":[7,8,9],\"limit\":5}", "{\"item\":{\"id\":7},\"round\":0}",
				"{\"item\":null,\"round\":1}", "{\"item\":\"Printer\",\"round\":2}",
				"{\"cis\":[\"CI 1\",\"CI 2\",\"CI 3\"]}");
		assertEquals(List.of("run-started script_1 loop_1 script_2 script_3", "node-started script_1",
				"node-ended script_1 done null", "node-started loop_1", "loop-has-rounds loop_1 3",
				"node-started script_2 loop_1[0]", "node-ended script_2 done null loop_1[0]",
				"round-ended loop_1 loop_1[0]", "node-started script_2 loop_1[1]",
				"node-ended script_2 done null loop_1[1]", "round-ended loop_1 loop_1[1]",
				"node-started script_2 loop_1[2]", "node-ended script_2 done null loop_1[2]",
				"round-ended loop_1 loop_1[2]", "node-ended loop_1 done null", "node-started script_3",
				"node-ended script_3 done null"), reports.steps());
	}

	@Test
	void startRunsTheScriptOneTimeInEachOuterRoundWithItsElementWhenAScriptGivesTheItemsOfAnInnerLoop()
			throws Exception {
		FakeRunScriptEngine engine = returningInTurn("[\"eth0\",\"eth1\"]", "5", "5", "[\"eth2\"]", "5");

		start(aLoopInALoop("[ { \"ports\": [ 1, 2 ] }, { \"ports\": [ 3 ] } ]"), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{\"ports\":[1,2]}", "{\"port\":\"eth0\"}", "{\"port\":\"eth1\"}", "{\"ports\":[3]}",
				"{\"port\":\"eth2\"}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "null" })
	void startExecutesTheNextEntryWithoutARoundWhenTheScriptOfTheItemsReturnsAnEmptyListOrNull(String returned)
			throws Exception {
		FakeRunScriptEngine engine = returningInTurn(returned, "5");

		start(aScriptBeforeOtherNodes("{}").withNode("script_2", aScript("{ \"cis\": \"{#script_1[*].result}\" }")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{}", "{\"cis\":[]}");
		assertEquals(List.of("run-started loop_1 script_1 script_2", "node-started loop_1", "loop-has-rounds loop_1 0",
				"node-ended loop_1 done null", "node-started script_2", "node-ended script_2 done null"),
				reports.steps());
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("scriptsWithoutAList")
	void startFailsTheLoopBeforeTheFirstRoundWhenTheScriptOfTheItemsGivesNoList(String description, String code,
			ScriptOutcome outcome) throws Exception {
		start(aScriptBeforeOtherNodes("{}"), FakeRunScriptEngine.thatRuns(outcome));

		assertErrors(singleEnd().errors(), "loop_1 /draft/nodes/loop_1/items/$oc_script " + code);
		assertFailedBeforeTheFirstRound();
	}

	static Stream<Arguments> scriptsWithoutAList() {
		return Stream.of(arguments("a text", "wrong-result", new ScriptOutcome.Returned("\"hidden4711\"")),
				arguments("no value", "wrong-result", new ScriptOutcome.WrongResult()),
				arguments("an error", "script-failed", new ScriptOutcome.Failed("TypeError", 1)),
				arguments("a script above a limit", "above-limit", new ScriptOutcome.AboveLimit(Limit.TIME, 5)));
	}

	/// No webhook started the run, so the input has no value.
	@Test
	void startFailsTheLoopBeforeTheFirstRoundAndRunsNoScriptWhenAnInputOfTheItemsHasNoValue() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("[1, 2]");

		start(aScriptBeforeOtherNodes("{ \"tickets\": \"{#webhook.body.$.tickets}\", \"limit\": 5 }"), engine);

		assertErrors(singleEnd().errors(),
				"loop_1 /draft/nodes/loop_1/items/$oc_script/inputs/tickets missing-value");
		assertEquals("no-part", singleEnd().errors().getFirst().reason());
		assertEquals(List.of(), engine.runs(), "the scripts that started");
		assertFailedBeforeTheFirstRound();
	}

	/// The list is complete before the first round of the inner LOOP, so its error has no number for this LOOP.
	@Test
	void startGivesOnlyTheOuterRoundInTheErrorWhenTheScriptOfTheItemsOfAnInnerLoopReturnsAText() throws Exception {
		start(aLoopInALoop("[ { \"ports\": [ 1 ] }, { \"ports\": [ 2 ] }, { \"ports\": [ 3 ] } ]"),
				returningInTurn("[\"eth0\"]", "5", "\"hidden4711\""));

		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "loop_2 /draft/nodes/loop_2/items/$oc_script wrong-result");
		assertEquals(List.of(1), end.errors().getFirst().rounds());
		assertEquals(List.of("node-started loop_2 loop_1[1]", "node-ended loop_2 failed null loop_1[1]",
				"node-ended loop_1 stopped null"), reports.steps().subList(reports.steps().size() - 3, reports.steps().size()));
	}

	/// The run has 1 thread of its own and 1 thread for each open round.
	@Test
	void startOpens3RoundsWhenAScriptGivesTheItemsAndTheConcurrencyIs3() {
		FakeRunScriptEngine engine = FakeRunScriptEngine
			.thatRuns(code -> new ScriptOutcome.Returned(code.equals(ITEMS_CODE) ? "[1,2,3,4,5]" : "5"));
		StopPoint body = engine.holdOpen(BODY_CODE);

		startWithoutAWait(WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Script("script_1"))))
			.withNode("loop_1", "{ \"type\": \"loop\", \"concurrency\": 3, \"items\": " + scriptOf(ITEMS_CODE) + " }")
			.withNode("script_1", aScript("{}")), engine);

		until(() -> startsOf(engine, BODY_CODE) >= 3, "3 rounds are open");
		awaitTheWaitOfEachThread(4);
		assertEquals(3, startsOf(engine, BODY_CODE), "the open rounds");
		body.letItGoOn();
		awaitTheEnd();
		assertEquals(COMPLETED, singleEnd());
		assertEquals(5, startsOf(engine, BODY_CODE), "the rounds");
	}

	/// The LOOP with the expression has an empty body, because a node in it would wait for the place of a script.
	@Test
	void startOpensOnly20ScriptsAndExecutesALoopWithAnExpressionWhen25OtherLoopsHaveAScriptAsTheirItems() {
		FakeRunScriptEngine engine = FakeRunScriptEngine
			.thatRuns(code -> new ScriptOutcome.Returned(code.equals(ITEMS_CODE) ? "[1]" : "5"));
		StopPoint items = engine.holdOpen(ITEMS_CODE);
		WorkflowFixture workflow = WorkflowFixture.withOrder(new Parallel("parallel_1",
				IntStream.rangeClosed(0, 25)
					.mapToObj(i -> List.<OrderEntry>of(
							new Loop("loop_" + i, i == 25 ? List.of() : List.of(new Script("script_" + i)))))
					.toList()));
		IntStream.range(0, 25).forEach(i -> workflow.withNode("loop_" + i, aLoop(scriptOf(ITEMS_CODE))));

		startWithoutAWait(workflow, engine);

		until(() -> startsOf(engine, ITEMS_CODE) >= 20 && reports.steps().contains("node-ended loop_25 done null"),
				"20 scripts are open, and the LOOP with the expression is done");
		// The run, its 26 branches, and the rounds of the LOOP with the expression.
		awaitTheWaitOfEachThread(28);
		assertEquals(20, startsOf(engine, ITEMS_CODE), "the open scripts");
		items.letItGoOn();
		awaitTheEnd();
		assertEquals(COMPLETED, singleEnd());
		assertEquals(25, startsOf(engine, ITEMS_CODE), "the scripts that gave the items");
	}

	/// The LOOPs are the last entries of their branches, so only they can tell the run that the stop prevented their rounds.
	@Test
	void stopLetsTheOpenScriptOfTheItemsEndAndStartsNoRoundAndNoWaitingScriptWhen2LoopsHaveAScript() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("[1, 2]");

		stopDuringAnOpenAndAWaitingScript(engine, "node-ended loop_1 stopped null");

		assertEquals(STOPPED, singleEnd());
		assertNoRoundAndNoWaitingScriptStarted(engine);
	}

	/// The error comes after the stop, so the stop stays the reason of the end state.
	@Test
	void stopGivesStoppedWithTheErrorWhenTheOpenScriptOfTheItemsFailsAfterTheStop() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));

		stopDuringAnOpenAndAWaitingScript(engine, "node-ended loop_1 failed null");

		assertEquals(RunEndState.STOPPED, singleEnd().state());
		assertErrors(singleEnd().errors(), "loop_1 /draft/nodes/loop_1/items/$oc_script script-failed");
		assertNoRoundAndNoWaitingScriptStarted(engine);
	}

	@Test
	void stopGivesStoppedWithWrongResultWhenTheOpenScriptOfTheItemsGivesNoValueAfterTheStop() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.WrongResult());

		stopDuringAnOpenAndAWaitingScript(engine, "node-ended loop_1 failed null");

		assertEquals(RunEndState.STOPPED, singleEnd().state());
		assertErrors(singleEnd().errors(), "loop_1 /draft/nodes/loop_1/items/$oc_script wrong-result");
		assertNoRoundAndNoWaitingScriptStarted(engine);
	}

	private void stopDuringAnOpenAndAWaitingScript(FakeRunScriptEngine engine, String endOfTheLoopWithTheOpenScript) {
		StopPoint open = engine.holdOpen(ITEMS_CODE);
		StopPoint waiting = engine.holdBeforeTheStart(OTHER_ITEMS_CODE);
		RunIntake intake = startWithoutAWait(WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(new Loop("loop_1", List.of(new Script("script_1")))),
							List.of(new Loop("loop_2", List.of(new Script("script_2")))))))
			.withNode("loop_1", aLoop(scriptOf(ITEMS_CODE)))
			.withNode("loop_2", aLoop(scriptOf(OTHER_ITEMS_CODE))), engine);
		until(() -> open.isReached() && waiting.isReached(), "1 script is open, and the other one waits");

		intake.stop(RUN);
		open.letItGoOn();
		until(() -> reports.steps().contains(endOfTheLoopWithTheOpenScript), endOfTheLoopWithTheOpenScript);
		waiting.letItGoOn();
		awaitTheEnd();
	}

	private void assertNoRoundAndNoWaitingScriptStarted(FakeRunScriptEngine engine) {
		assertEquals(1, engine.runs().size(), "the scripts that started");
		assertTrue(reports.steps().contains("node-ended loop_2 stopped null"), "the LOOP with the waiting script is stopped");
		assertEquals(List.of(),
				reports.steps().stream().filter(step -> step.startsWith("loop-has-rounds ") || step.contains("[")).toList(),
				"the number of the rounds of a LOOP, and the steps in a round");
	}

	private static WorkflowFixture aScriptBeforeOtherNodes(String inputs) {
		return WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Script("script_1"))), new Script("script_2"))
			.withNode("loop_1", aLoop(scriptOf(ITEMS_CODE, inputs)));
	}

	private static WorkflowFixture aLoopInALoop(String cis) {
		return WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Loop("loop_2", List.of(new Script("script_1"))))))
			.withVariable("cis", valueOf(cis))
			.withNode("loop_1", aLoop("\"{#global.cis}\""))
			.withNode("loop_2", aLoop(scriptOf(OTHER_ITEMS_CODE, "{ \"ports\": \"{#loop_1.item.$.ports}\" }")))
			.withNode("script_1", aScript("{ \"port\": \"{#loop_2.item.$}\" }"));
	}

	private static String aLoop(String jsonOfTheItems) {
		return "{ \"type\": \"loop\", \"items\": " + jsonOfTheItems + " }";
	}

	private static String aScript(String inputs) {
		return "{ \"type\": \"script\", \"code\": " + jsonOf(BODY_CODE) + ", \"inputs\": " + inputs + " }";
	}

	private static FakeRunScriptEngine returningInTurn(String... results) {
		Iterator<String> next = List.of(results).iterator();
		return FakeRunScriptEngine.thatRuns(_ -> new ScriptOutcome.Returned(next.next()));
	}

	private static long startsOf(FakeRunScriptEngine engine, String code) {
		return engine.runs().stream().filter(run -> run.code().equals(code)).count();
	}

	private static void assertInputs(FakeRunScriptEngine engine, String... expected) {
		assertEquals(Stream.of(expected).map(JsonFixture::valueOf).toList(),
				engine.runs().stream().map(run -> valueOf(run.inputs())).toList());
	}

	private void assertFailedBeforeTheFirstRound() {
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertEquals(List.of("run-started loop_1 script_1 script_2", "node-started loop_1",
				"node-ended loop_1 failed null"), reports.steps());
	}

	private void start(WorkflowFixture workflow, FakeRunScriptEngine engine) throws InterruptedException {
		HeldThreads ofTheRun = new HeldThreads();
		intake(engine, ofTheRun).start(core.seal(workflow.jobMessage()));
		ofTheRun.runToTheEnd();
	}

	/// Each thread ends with the JVM, so a run that never ends fails the test and does not hold the build.
	private RunIntake startWithoutAWait(WorkflowFixture workflow, FakeRunScriptEngine engine) {
		RunIntake intake = intake(engine, work -> {
			Thread thread = Thread.ofPlatform().daemon().unstarted(work);
			threads.add(thread);
			return thread;
		});
		intake.start(core.seal(workflow.jobMessage()));
		return intake;
	}

	private RunIntake intake(FakeRunScriptEngine engine, ThreadFactory threadsOfTheRun) {
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, AN_HOUR_BEFORE,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), Optional.of(engine)),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threadsOfTheRun);
	}

	private void awaitTheWaitOfEachThread(int number) {
		until(() -> threads.size() == number && threads.stream().allMatch(RunLoopScriptTest::isAtRest),
				number + " threads wait or are at their end");
	}

	/// A pause of the flow has no blocker, and its thread goes on without the test.
	private static boolean isAtRest(Thread thread) {
		return switch (thread.getState()) {
			case TERMINATED -> true;
			case WAITING, TIMED_WAITING -> LockSupport.getBlocker(thread) != null;
			case NEW, RUNNABLE, BLOCKED -> false;
		};
	}

	private void awaitTheEnd() {
		until(() -> !reports.ended().isEmpty(), "the end of the run");
	}

	private void until(BooleanSupplier condition, String description) {
		long start = System.nanoTime();
		while (!condition.getAsBoolean()) {
			boolean isOver = !reports.ended().isEmpty();
			assertTrue(!isOver || condition.getAsBoolean(),
					() -> "The run ended before this: " + description + ". " + reports.ended());
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), description);
			Thread.onSpinWait();
		}
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

}
