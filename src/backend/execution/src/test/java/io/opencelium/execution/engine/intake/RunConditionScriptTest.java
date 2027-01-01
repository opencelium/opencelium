package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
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
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Run;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The result of a script selects the branch of an IF, as the result of an expression does:
 * <ul>
 * <li>{@code true} selects {@code then}, and {@code false} selects {@code else}. Only the nodes of this branch start.</li>
 * <li>The code gets its inputs with the values of the run and with their JSON types. It runs 1 time for the IF.</li>
 * <li>Each other value, and a script that gives no value, is {@code wrong-result}. The message names the 2 values that a
 * condition accepts, also when the code only has no {@code return}. A large value has no other code, because the condition
 * refuses it too.</li>
 * <li>A script that stops with an error gives {@code script-failed} with the error name and the line. A script above a
 * limit gives {@code above-limit}, and the message has the setting key and the limit.</li>
 * <li>An input without a value gives its error at its full place, and the script does not start then. The run has the errors
 * of all inputs together.</li>
 * <li>An IF with an open script is 1 of the 20 open nodes that a run can have, together with the script nodes. The next one
 * does not start until a place is free, and it never starts when an open condition fails the run. The IF gives its place
 * back before its branch executes, so many of them cannot wait for each other for all time. An IF with an expression takes
 * no place.</li>
 * </ul>
 * Each error of the script itself is at the script in the condition. The IF is then failed without a branch, the run is
 * failed, and no node of the 2 branches and no later node starts.
 * <p>
 * A fake script engine gives the outcome of each script, and it reads no JavaScript. No error shows the code or a result:
 * the code and the incorrect results have the text {@code hidden4711}. No request goes out, because no branch that executes
 * has a node with a request.
 */
class RunConditionScriptTest {

	private static final String SCRIPT = "/draft/nodes/if_1/condition/$oc_script";

	/** The code has 3 lines. */
	private static final String CODE = "const ticket = 'hidden4711';\n\nreturn ticket.owner.isOpen;";

	private static final RunEndReport COMPLETED = new RunEndReport(SealedJobMessages.RUN, RunEndState.COMPLETED, List.of(),
			List.of());

	private static final int LONGEST_WAIT_SECONDS = 10;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	/** The point of each script that the test holds open, by the code of the script. */
	private final Map<String, StopPoint> heldScripts = new ConcurrentHashMap<>();

	/** The thread of a run with held scripts, and the thread of each of its branches. */
	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	/** The code of the held script that returns a text; {@code null} when each one returns {@code true}. */
	private volatile String codeThatReturnsAText;

	/** The thread of the script that returned a text, until its next look at the clock. */
	private final AtomicReference<Thread> threadOfTheText = new AtomicReference<>();

	/** Holds this thread at its next look at the clock. The stop sign looks at the clock before it takes an error. */
	private final StopPoint beforeTheStopSign = new StopPoint();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/**
	 * The script and the IF in each branch read the global variable, and the last IF reads it after them. So a run that ends
	 * the reads of the incorrect branch, or the reads of a node 2 times, is not completed.
	 */
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "true, then, if_2", "false, else, if_3" })
	void startExecutesOnlyTheNodesOfTheBranchThatTheResultSelectsWhenTheConditionIsAScript(String result, String branch,
			String started) throws Exception {
		String readsTheLimit = "{ \"type\": \"if\", \"condition\": \"{#global.limit} == 5\" }";

		start(WorkflowFixture
			.withOrder(
					new If("if_1", List.of(new If("if_2", List.of(), List.of())),
							List.of(new If("if_3", List.of(), List.of()))),
					new If("if_4", List.of(), List.of()))
			.withVariable("limit", 5)
			.withNode("if_1", anIfWith(scriptOf(CODE, "{ \"limit\": \"{#global.limit}\" }")))
			.withNode("if_2", readsTheLimit)
			.withNode("if_3", readsTheLimit)
			.withNode("if_4", readsTheLimit), FakeRunScriptEngine.returning(result));

		assertEquals(List.of("run-started if_1 if_2 if_3 if_4", "node-started if_1",
				"node-ended if_1 done null " + branch, "node-started " + started, "node-ended " + started + " done null then",
				"node-started if_4", "node-ended if_4 done null then"), reports.steps());
		assertEquals(COMPLETED, singleEnd());
	}

	/** The script node before the IF gives the number of the open tickets. No webhook started the run, so no title is there. */
	@Test
	void startRunsTheScriptOneTimeWithTheValuesOfTheRunWhenTheInputsOfTheConditionHaveReferences() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine
			.thatRuns(code -> new ScriptOutcome.Returned(code.equals(CODE) ? "true" : "{\"open\":2}"));
		String inputs = """
				{ "open": "{#script_1.result.$.open}", "text": "Open: {#script_1.result.$.open}",
				  "isBelow": { "$oc_expr": "{#script_1.result.$.open} < {#global.limit}" },
				  "filter": { "states": [ "new", "{#global.limit}" ] }, "title": "{#webhook.body.$.title?}" }""";

		start(WorkflowFixture.withOrder(new Script("script_1"), new If("if_1", List.of(), List.of()))
			.withVariable("limit", 5)
			.withNode("script_1", "{ \"type\": \"script\", \"code\": \"return 7;\" }")
			.withNode("if_1", anIfWith(scriptOf(CODE, inputs))), engine);

		assertEquals(List.of("return 7;", CODE), engine.runs().stream().map(Run::code).toList());
		assertEquals(valueOf("""
				{ "open": 2, "text": "Open: 2", "isBelow": true, "filter": { "states": [ "new", 5 ] }, "title": null }"""),
				valueOf(engine.runs().getLast().inputs()));
		assertEquals(RunEndState.COMPLETED, singleEnd().state());
	}

	/** The texts have the letters of a truth value, but a condition does not change the JSON type of a result. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "\"true\"", "\"false\"", "\"\"", "null", "0", "1", "[true]",
			"{\"hidden4711\":true}" })
	void startFailsTheIfWithWrongResultWhenTheScriptOfTheConditionReturnsNoTruthValue(String result) throws Exception {
		start(aScriptBeforeOtherNodes("{}"), FakeRunScriptEngine.returning(result));

		assertFailedAtTheScript(anError("wrong-result", null, null), "true", "false");
	}

	@Test
	void startFailsTheIfWithWrongResultWhenTheScriptOfTheConditionGivesNoValue() throws Exception {
		start(aScriptBeforeOtherNodes("{}"), FakeRunScriptEngine.thatRuns(new ScriptOutcome.WrongResult()));

		assertFailedAtTheScript(anError("wrong-result", null, null), "true", "false");
	}

	/** A field of a request gives {@code above-limit} for this list. A condition accepts no list, so its size has no effect. */
	@Test
	void startFailsTheIfWithWrongResultWhenTheScriptOfTheConditionReturnsAListWithTooManyLevelsForAField()
			throws Exception {
		start(aScriptBeforeOtherNodes("{}"), FakeRunScriptEngine.returning("[".repeat(1_001) + "]".repeat(1_001)));

		assertFailedAtTheScript(anError("wrong-result", null, null), "true", "false");
	}

	/** The script engine gives no line for too many calls in each other. */
	@ParameterizedTest(name = "{0} in line {1}")
	@CsvSource(nullValues = "null", value = { "TypeError, 3", "RangeError, null" })
	void startFailsTheIfWithScriptFailedWhenTheScriptOfTheConditionStopsWithAnError(String name, Integer line)
			throws Exception {
		start(aScriptBeforeOtherNodes("{}"), FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed(name, line)));

		assertFailedAtTheScript(anError("script-failed", line, name), name);
	}

	/** The last limit is the one of the process, and no setting changes it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "TIME, 45, runs.max-script-seconds", "MEMORY, 256, runs.max-script-memory-mb",
			"PROCESS_MEMORY, 96, process" })
	void startFailsTheIfWithAboveLimitWhenTheScriptOfTheConditionIsAboveALimit(Limit limit, int value, String cause)
			throws Exception {
		start(aScriptBeforeOtherNodes("{}"), FakeRunScriptEngine.thatRuns(new ScriptOutcome.AboveLimit(limit, value)));

		assertFailedAtTheScript(anError("above-limit", null, null), cause, String.valueOf(value));
	}

	/** No webhook started the run, so 2 of the 3 inputs have no value. The script would give a truth value. */
	@Test
	void startFailsTheIfWithTheErrorOfEachInputAndRunsNoScriptWhen2InputsOfTheConditionHaveNoValue() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("true");

		start(aScriptBeforeOtherNodes("""
				{ "title": "{#webhook.body.$.title}", "limit": 5,
				  "filter": { "a/b": [ 1, { "$oc_expr": "{#webhook.body.$.limit} > 5" } ] } }"""), engine);

		assertErrors(singleEnd().errors(), "if_1 " + SCRIPT + "/inputs/title missing-value",
				"if_1 " + SCRIPT + "/inputs/filter/a~1b/1/$oc_expr missing-value");
		assertEquals(List.of("no-part", "no-part"),
				singleEnd().errors().stream().map(ReportedError::reason).toList());
		assertEquals(List.of(), engine.runs(), "the scripts that started");
		assertFailedWithoutALaterNode();
	}

	/** The conditions and the script nodes have the 20 places together. */
	@Test
	void startLetsTheNextIfOrScriptNodeWaitForTheEndOfAnOpenScriptWhen25BranchesHaveAScript() {
		List<String> aliases = IntStream.range(0, 25).mapToObj(i -> (i % 2 == 0 ? "if_" : "script_") + i).toList();
		startWithHeldScripts(aliases, aBranchForEach(aliases));

		until(() -> openedScripts() >= 20, "20 scripts are open");
		awaitTheWaitOfEachThread(26);
		assertEquals(20, openedScripts(), "the open scripts");
		assertEquals(20, started().size(), "the nodes with a report of their start");

		heldScripts.values().stream().filter(StopPoint::isReached).findFirst().orElseThrow().letItGoOn();
		until(() -> openedScripts() >= 21, "the next script is open after the end of 1 script");
		awaitTheWaitOfEachThread(26);
		assertEquals(21, openedScripts(), "the scripts that started until the end of 1 script");
		assertEquals(21, started().size(), "the nodes with a report of their start after the end of 1 script");

		assertCompletedAfterTheEndOfEachScript();
		assertEquals(Set.copyOf(aliases), started(), "the nodes with a report of their start at the end");
	}

	/**
	 * The test holds the failed IF directly before its error sets the stop sign. When the IF gave its place back too early, a
	 * waiting IF goes on at this moment. The other scripts end only after the error.
	 */
	@Test
	void startStartsNoWaitingIfAndFailsTheRunWhenTheScriptOfAnOpenConditionReturnsAText() {
		startWithHeldScripts(ifs(25), aBranchForEach(ifs(25)));
		until(() -> openedScripts() >= 20, "20 scripts are open");
		awaitTheWaitOfEachThread(26);
		Set<String> open = started();
		assertEquals(20, open.size(), "the IFs with a report of their start");
		List<Thread> waiting = threads.stream().filter(thread -> thread.getState() == Thread.State.WAITING).toList();
		String failed = open.iterator().next();
		String endOfTheFailedIf = "node-ended " + failed + " failed null";

		codeThatReturnsAText = codeOf(failed);
		heldScripts.get(codeOf(failed)).letItGoOn();
		until(() -> beforeTheStopSign.isReached() || reports.steps().contains(endOfTheFailedIf),
				"the condition has its error");
		assertFalse(oneGoesOn(waiting), "a waiting IF gets the place of the failed one before the stop sign");
		beforeTheStopSign.letItGoOn();
		until(() -> reports.steps().contains(endOfTheFailedIf), endOfTheFailedIf);
		endEachScript();

		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertErrors(singleEnd().errors(), failed + " /draft/nodes/" + failed + "/condition/$oc_script wrong-result");
		assertEquals(open, started(), "the IFs with a report of their start at the end");
		assertEquals(20, openedScripts(), "the scripts that started until the end");
	}

	/** The script node in each branch needs a place too. All 20 places are taken before the first condition has its result. */
	@Test
	void startCompletesTheRunWhenMoreThan20IfsWithAScriptHaveANodeThatNeedsAPlaceInTheirBranch() {
		startWithHeldScripts(ifs(25),
				IntStream.range(0, 25)
					.mapToObj(i -> List.<OrderEntry>of(new If("if_" + i, List.of(new Script("script_" + i)), List.of())))
					.toList());
		until(() -> openedScripts() >= 20, "20 scripts are open");

		assertCompletedAfterTheEndOfEachScript();

		assertEquals(25, reports.steps().stream().filter(step -> step.matches("node-ended script_\\d+ done null")).count(),
				"the script nodes that are done");
	}

	/** The IF with the expression starts when the 20 scripts of the other branches are open, and they stay open. */
	@Test
	void startExecutesAnIfWithAnExpressionWhen20ConditionsHaveAnOpenScript() {
		reports.atTheStartOfTheNode("if_20", () -> until(() -> openedScripts() == 20, "20 scripts are open"));
		startWithHeldScripts(ifs(20), aBranchForEach(ifs(21)));

		until(() -> reports.steps().contains("node-ended if_20 done null then"), "the IF with the expression is done");

		assertCompletedAfterTheEndOfEachScript();
	}

	/**
	 * @param inputs the inputs of the script as a JSON object
	 * @return a workflow with the script as the condition of {@code if_1}, with a node in each branch and after the IF
	 */
	private static WorkflowFixture aScriptBeforeOtherNodes(String inputs) {
		return WorkflowFixture
			.withOrder(new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))),
					new Step("notify_1"))
			.withNode("if_1", anIfWith(scriptOf(CODE, inputs)));
	}

	/** @param script the script of the condition as JSON */
	private static String anIfWith(String script) {
		return "{ \"type\": \"if\", \"condition\": " + script + " }";
	}

	/** @return the expected error at the script of the condition, without its message */
	private static ReportedError anError(String code, Integer line, String name) {
		return new ReportedError("if_1", SCRIPT, code, null, line, name, null, null, null, null, "");
	}

	/**
	 * Asserts that a run of {@link #aScriptBeforeOtherNodes} has only this error, and that no node after the condition
	 * started.
	 *
	 * @param expected       the error without its message
	 * @param partsOfMessage each text that the message must have
	 */
	private void assertFailedAtTheScript(ReportedError expected, String... partsOfMessage) {
		List<ReportedError> errors = singleEnd().errors();
		assertErrors(errors, expected.alias() + " " + expected.path() + " " + expected.code());
		ReportedError error = errors.getFirst();
		assertEquals(expected, new ReportedError(error.alias(), error.path(), error.code(), error.position(), error.line(),
				error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(), ""));
		for (String part : partsOfMessage) {
			assertTrue(error.message().contains(part), "\"" + part + "\" is not in the message: " + error.message());
		}
		assertFailedWithoutALaterNode();
	}

	private void assertFailedWithoutALaterNode() {
		assertEquals(RunEndState.FAILED, singleEnd().state());
		assertEquals(List.of("run-started if_1 createCI_1 skipTicket_1 notify_1", "node-started if_1",
				"node-ended if_1 failed null"), reports.steps());
	}

	/** Starts the run before its latest start time, and waits for the end of its thread. */
	private void start(WorkflowFixture workflow, FakeRunScriptEngine scriptEngine) throws InterruptedException {
		HeldThreads threadOfTheRun = new HeldThreads();
		intake(scriptEngine, threadOfTheRun).start(core.seal(workflow.jobMessage()));
		threadOfTheRun.runToTheEnd();
	}

	/**
	 * Starts a run with 1 Parallel, and does not wait for its end. Each held script stays open until the test lets it go on,
	 * and it then gives {@code true}. Each thread ends with the JVM, so a run that never ends fails the test and does not
	 * hold the build.
	 *
	 * @param held     the alias of each IF whose condition is a held script, and of each script node with a held script.
	 *                 Each other IF has an expression, and each other script node has a script that ends immediately.
	 * @param branches the entries of each branch of the Parallel
	 */
	private void startWithHeldScripts(List<String> held, List<List<OrderEntry>> branches) {
		WorkflowFixture workflow = WorkflowFixture.withOrder(new Parallel("parallel_1", branches));
		for (String alias : held) {
			String code = codeOf(alias);
			heldScripts.put(code, new StopPoint());
			workflow.withNode(alias, isAnIf(alias) ? anIfWith(scriptOf(code))
					: "{ \"type\": \"script\", \"code\": " + jsonOf(code) + " }");
		}
		intake(FakeRunScriptEngine.thatRuns(this::outcomeOf), work -> {
			Thread thread = Thread.ofPlatform().daemon().unstarted(work);
			threads.add(thread);
			return thread;
		}).start(core.seal(workflow.jobMessage()));
	}

	/** Runs on the thread of the node. A script that is open at the stop of the run can end with it. */
	private ScriptOutcome outcomeOf(String code) {
		StopPoint held = heldScripts.get(code);
		if (held == null) {
			return new ScriptOutcome.Returned("5");
		}
		try {
			held.run();
		}
		catch (AssertionError ended) {
			if (Thread.currentThread().isInterrupted()) {
				// The script engine does the same when somebody interrupts its caller.
				throw new CancellationException();
			}
			throw ended;
		}
		if (code.equals(codeThatReturnsAText)) {
			threadOfTheText.set(Thread.currentThread());
			return new ScriptOutcome.Returned("\"hidden4711\"");
		}
		return new ScriptOutcome.Returned("true");
	}

	private static List<String> ifs(int number) {
		return IntStream.range(0, number).mapToObj(i -> "if_" + i).toList();
	}

	private static boolean isAnIf(String alias) {
		return alias.startsWith("if_");
	}

	/** @return for each alias, a branch with only this IF or this script node */
	private static List<List<OrderEntry>> aBranchForEach(List<String> aliases) {
		return aliases.stream()
			.map(alias -> List.<OrderEntry>of(isAnIf(alias) ? new If(alias, List.of(), List.of()) : new Script(alias)))
			.toList();
	}

	/** @return a code that no other node has */
	private static String codeOf(String alias) {
		return "/* " + alias + " */ return true;";
	}

	/** @return the number of the held scripts that started until now, also of each one that the test let go on */
	private long openedScripts() {
		return heldScripts.values().stream().filter(StopPoint::isReached).count();
	}

	/** @return the alias of each node with a report of its start until now, without the Parallel */
	private Set<String> started() {
		return reports.steps()
			.stream()
			.filter(step -> step.startsWith("node-started ") && !step.endsWith(" parallel_1"))
			.map(step -> step.substring("node-started ".length()))
			.collect(Collectors.toSet());
	}

	/** Returns when no thread of the run can do more work until the test lets a script go on. */
	private void awaitTheWaitOfEachThread(int number) {
		until(() -> threads.size() == number && threads.stream()
			.map(Thread::getState)
			.allMatch(state -> state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING
					|| state == Thread.State.TERMINATED),
				"each thread waits or is at its end");
	}

	/** @return {@code true} when 1 of these threads, which all wait, goes on in the next 100 milliseconds */
	private static boolean oneGoesOn(List<Thread> waiting) {
		long start = System.nanoTime();
		while (System.nanoTime() - start < TimeUnit.MILLISECONDS.toNanos(100)) {
			if (waiting.stream().anyMatch(thread -> thread.getState() != Thread.State.WAITING)) {
				return true;
			}
			Thread.onSpinWait();
		}
		return false;
	}

	/** Lets all held scripts go on, and returns after the end of the run. */
	private void endEachScript() {
		heldScripts.values().forEach(StopPoint::letItGoOn);
		until(() -> !reports.ended().isEmpty(), "the run ends");
	}

	private void assertCompletedAfterTheEndOfEachScript() {
		endEachScript();
		assertEquals(COMPLETED, singleEnd());
	}

	/** Returns when the condition is true. A run that ends before that fails the test immediately, and so do 10 seconds. */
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

	private RunIntake intake(FakeRunScriptEngine scriptEngine, ThreadFactory threadsOfTheRun) {
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock(),
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), Optional.of(scriptEngine)),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS), EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threadsOfTheRun);
	}

	/** @return a clock that stands still, an hour before the latest start time of the run */
	private Clock clock() {
		InstantSource source = () -> {
			if (threadOfTheText.compareAndSet(Thread.currentThread(), null)) {
				beforeTheStopSign.run();
			}
			return AN_HOUR_BEFORE.instant();
		};
		return source.withZone(ZoneOffset.UTC);
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

}
