package io.opencelium.execution.engine.intake;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.LongestRunTime;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeRetry;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.assertion.NodeAssertions;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeLoops;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run executes on its own thread, and each change of it gives a report: the start of the run with the alias of each node,
 * the start and the end of each node, and the end of the run.
 * <ul>
 * <li>An IF calculates its condition with the values of the run, and only the nodes of 1 branch start. A text as the
 * result, and a condition without a value, fail the IF. The error has the place in the condition, but no value of the
 * run.</li>
 * <li>A later node can ask for the value of a node in the other branch. It gets the answer that there is no value.</li>
 * <li>The branches of a Parallel execute on threads of the application, and the run ends after all of them.</li>
 * <li>A node whose fields have no value in the run sends nothing. The run is failed with each error of the node, and no
 * later node starts.</li>
 * <li>An exception or a fault of the JVM before the first node is an internal error. The run is failed with
 * {@code internal-error} and an error ID, and no node starts. The report of the end is then the only one, so it has the
 * alias of each node.</li>
 * <li>A run that gets its thread at its latest start time or later sends nothing. It is failed with
 * {@code start-too-late}, and this report is the only one.</li>
 * <li>A stop that comes before the next try of a failed node prevents this try, so it gives the end state of the run.</li>
 * </ul>
 * A run without a webhook has no start data, so a reference to the body of the webhook has no value. A run with start
 * data gives a query name that occurs 1 time as a text, and a query name that occurs more times as a list of texts. No
 * server listens at the address of the nodes, so a request gives the error {@code no-connection}.
 */
class RunExecutionTest {

	private static final RunEndReport COMPLETED = new RunEndReport(SealedJobMessages.RUN, RunEndState.COMPLETED, List.of(),
			List.of());

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	/** 1 hour before the latest start time of the run. */
	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final RunExecution execution = new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS),
			EVALUATION_THREADS, CalculationFixture.calculation(),
			new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes());

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void startFailsTheRunWithBothErrorsAndStartsNoLaterNodeWhen2FieldsOfTheFirstNodeHaveNoValue() throws Exception {
		intake().start(core.seal(aRunWithoutItsStartData()));
		threads.runToTheEnd();

		assertTheStepsOfARunWithoutItsStartData();
		RunEndReport end = singleEnd();
		assertEquals(SealedJobMessages.RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1/request/body/title missing-value",
				"createCI_1 /draft/nodes/createCI_1/request/body/team missing-value");
		assertEquals(List.of("no-part", "no-part"), end.errors().stream().map(ReportedError::reason).toList());
	}

	@Test
	void startExecutesTheRunOnlyOnTheThreadOfTheRunWhenTheWorkflowHasNoMistake() throws Exception {
		intake().start(core.seal(aRunWithoutItsStartData()));

		assertEquals(List.of(), reports.steps(), "a report before the thread of the run");
		threads.runToTheEnd();
		assertTheStepsOfARunWithoutItsStartData();
		assertEquals(RunEndState.FAILED, singleEnd().state());
	}

	/** The engine accepts the run at 02:00, and the thread of the run gets its time only at 03:00. */
	@Test
	void startSendsNothingAndFailsTheRunWithStartTooLateWhenTheLatestStartTimeComesBeforeTheFlow() throws Exception {
		intake().start(core.seal(aRunWithoutItsStartData()));
		clock.moveTo(Instant.parse("2030-01-02T03:00:00Z"));

		threads.runToTheEnd();

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null start-too-late");
		assertEquals(List.of("createCI_1", "notify_1"), end.nodes().stream().sorted().toList());
		assertEquals(List.of(), reports.refused(), "the refused job messages");
	}

	/** A save accepts no text as the field {@code request}, so the examination has no error for it and throws. */
	@Test
	void startFailsTheRunWithAnInternalErrorAndEachNodeWhenTheExaminationOfTheWorkflowThrows() throws Exception {
		intake().start(core.seal(WorkflowFixture.withOrder(new Step("createCI_1"), new Step("notify_1"))
			.withNode("createCI_1", post("{ \"body\": \"%s\" }".formatted(NodeAssertions.HIDDEN)))
			.withNode("notify_1", post("\"%s\"".formatted(NodeAssertions.HIDDEN)))
			.jobMessage()));
		threads.runToTheEnd();

		assertOnlyAnInternalErrorBeforeTheFirstNode();
	}

	/** The memory of the JVM is not sufficient for the first report. The text of the fault has a value of the run. */
	@Test
	void startFailsTheRunWithAnInternalErrorAndStartsNoNodeWhenTheJvmHasAFaultBeforeTheFirstNode() throws Exception {
		reports.failAtTheStartOfARun(new OutOfMemoryError("No space for " + NodeAssertions.HIDDEN + "."));

		intake().start(core.seal(aRunWithoutItsStartData()));
		threads.runToTheEnd();

		assertOnlyAnInternalErrorBeforeTheFirstNode();
	}

	/** The first node of each branch has no value for its body, so it fails and sends nothing. */
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "1 == 1, then, createCI_1", "1 == 2, else, skipTicket_1" })
	void startExecutesOnlyTheNodesOfTheBranchThatTheConditionSelectsWhenTheWorkflowHasAnIf(String condition,
			String branch, String started) throws Exception {
		String body = "{ \"title\": \"{#webhook.body.$.title}\" }";

		start(WorkflowFixture
			.withOrder(new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))))
			.withNode("if_1", anIf(condition))
			.withRequestBody("createCI_1", body)
			.withRequestBody("skipTicket_1", body));

		assertEquals(List.of("run-started if_1 createCI_1 skipTicket_1", "node-started if_1",
				"node-ended if_1 done null " + branch, "node-started " + started, "node-ended " + started + " failed null"),
				reports.steps());
		assertErrors(singleEnd().errors(),
				started + " /draft/nodes/" + started + "/request/body/title missing-value");
	}

	/** The position is the one of the operator or of the reference. An error of the full condition has the position 0. */
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(quoteCharacter = '"', nullValues = "null",
			value = { "'hidden4711', wrong-result, 0, null", "5 < 'hidden4711', incorrect-value, 2, null",
					"5 == {#webhook.body.$.limit}, missing-value, 5, no-part" })
	void startFailsTheIfWithTheErrorOfItsConditionAndStartsNoLaterNodeWhenItHasNoTruthValue(String condition,
			String code, int position, String reason) throws Exception {
		start(WorkflowFixture.withOrder(new If("if_1", List.of(new Step("createCI_1")), List.of()), new Step("notify_1"))
			.withNode("if_1", anIf(condition)));

		assertEquals(List.of("run-started if_1 createCI_1 notify_1", "node-started if_1", "node-ended if_1 failed null"),
				reports.steps());
		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "if_1 /draft/nodes/if_1/condition " + code);
		assertEquals(position, end.errors().getFirst().position());
		assertEquals(reason, end.errors().getFirst().reason());
	}

	/** A number can have 1,000 digits. A correct expression cannot repair a value that is too large, so the message differs. */
	@Test
	void startFailsTheIfWithAboveLimitWhenAValueInItsConditionIsTooLarge() throws Exception {
		start(WorkflowFixture.withOrder(new If("if_1", List.of(), List.of()))
			.withNode("if_1", anIf("parseJson('" + "7".repeat(1001) + "') == 1")));

		RunEndReport end = singleEnd();
		assertErrors(end.errors(), "if_1 /draft/nodes/if_1/condition above-limit");
		String message = end.errors().getFirst().message();
		assertTrue(message.endsWith(" Use smaller values in the workflow."), message);
	}

	/** The second condition reads {@code createCI_1}, which is in the branch that the first condition does not select. */
	@Test
	void startCompletesTheRunWhenALaterConditionReadsANodeOfTheBranchThatDidNotExecute() throws Exception {
		start(WorkflowFixture
			.withOrder(new If("if_1", List.of(new Step("createCI_1")), List.of()), new If("if_2", List.of(), List.of()))
			.withNode("if_1", anIf("1 == 2"))
			.withNode("if_2", anIf("({#createCI_1.rs.body.$.id} orElse 'none') == 'none'")));

		assertEquals(List.of("run-started if_1 createCI_1 if_2", "node-started if_1", "node-ended if_1 done null else",
				"node-started if_2", "node-ended if_2 done null then"), reports.steps());
		assertEquals(new RunEndReport(SealedJobMessages.RUN, RunEndState.COMPLETED, List.of(), List.of()), singleEnd());
	}

	/**
	 * Each node reads the global variable, also each node in the 2 branches that do not execute. These branches have an IF
	 * and a Parallel, and an IF in a branch of the Parallel. The run ends the reads of each of these nodes not more than 1
	 * time: a second end, and a value that a node reads after the end of its reads, are an internal error. A missing end is
	 * not visible here. The branches that execute have only an IF without a node, so the run is completed without a request.
	 */
	@Test
	void startCompletesTheRunWhenTheNodesOfTheOtherBranchReadAValueInAnIfAndInAParallel() throws Exception {
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(
					new If("if_1", List.of(new If("if_2", List.of(), List.of())),
							List.of(new If("if_3", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))),
									new Parallel("parallel_1",
											List.of(List.of(new Step("notify_1")),
													List.of(new Step("closeTicket_1"),
															new If("if_4", List.of(new Step("archive_1")), List.of())))))),
					new If("if_5",
							List.of(new Parallel("parallel_2",
									List.of(List.of(new If("if_6", List.of(), List.of(new Step("tagCI_1")))),
											List.of(new Step("mailCI_1"))))),
							List.of(new If("if_7", List.of(), List.of()))))
			.withVariable("limit", 5)
			.withNode("if_5", anIf("{#global.limit} == 6"));
		List.of("if_1", "if_2", "if_3", "if_4", "if_6", "if_7")
			.forEach(alias -> workflow.withNode(alias, anIf("{#global.limit} == 5")));
		List.of("createCI_1", "skipTicket_1", "notify_1", "closeTicket_1", "archive_1", "tagCI_1", "mailCI_1")
			.forEach(alias -> workflow.withRequestBody(alias, "{ \"limit\": \"{#global.limit}\" }"));

		start(workflow);

		assertEquals(List.of(
				"run-started if_1 if_2 if_3 createCI_1 skipTicket_1 parallel_1 notify_1 closeTicket_1 if_4 archive_1"
						+ " if_5 parallel_2 if_6 tagCI_1 mailCI_1 if_7",
				"node-started if_1", "node-ended if_1 done null then", "node-started if_2",
				"node-ended if_2 done null then", "node-started if_5", "node-ended if_5 done null else",
				"node-started if_7", "node-ended if_7 done null then"), reports.steps());
		assertEquals(new RunEndReport(SealedJobMessages.RUN, RunEndState.COMPLETED, List.of(), List.of()), singleEnd());
	}

	/** Each branch has an IF without a node, so the run is completed without a request. */
	@Test
	void startCompletesTheRunAfterBothBranchesWhenTheWorkflowHasAParallel() throws Exception {
		start(WorkflowFixture
			.withOrder(new Parallel("parallel_1", List.of(List.of(new If("if_1", List.of(), List.of())),
					List.of(new If("if_2", List.of(), List.of())))), new If("if_3", List.of(), List.of()))
			.withNode("if_1", anIf("1 == 1"))
			.withNode("if_2", anIf("1 == 2")));

		List<String> steps = reports.steps();
		assertEquals(9, steps.size(), "the number of the reports before the end of the run");
		assertEquals(List.of("run-started parallel_1 if_1 if_2 if_3", "node-started parallel_1",
				"node-ended parallel_1 done null"), steps.subList(0, 3));
		assertEquals(Set.of("node-started if_1", "node-ended if_1 done null then", "node-started if_2",
				"node-ended if_2 done null else"), Set.copyOf(steps.subList(3, 7)));
		assertEquals(List.of("node-started if_3", "node-ended if_3 done null then"), steps.subList(7, steps.size()));
		assertEquals(3, threads.number(), "the threads of the application: 1 for the run and 1 for each branch");
		assertEquals(new RunEndReport(SealedJobMessages.RUN, RunEndState.COMPLETED, List.of(), List.of()), singleEnd());
	}

	@Test
	void startGivesEachRoundItsElementAndItsNumberAndALaterScriptAllResultsWhenTheWorkflowHasALoop() throws Exception {
		FakeRunScriptEngine engine = returningInTurn("\"CI 7\"", "\"CI 8\"", "\"CI 9\"", "null");

		start(WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Script("script_1"))), new Script("script_2"))
			.withVariable("tickets", valueOf("[ { \"id\": 7 }, { \"id\": 8 }, { \"id\": 9 } ]"))
			.withNode("loop_1", aLoop("{#global.tickets}"))
			.withNode("script_1", aScript("{ \"ticket\": \"{#loop_1.item.$.id}\", \"round\": \"{#loop_1.index}\" }"))
			.withNode("script_2", aScript("{ \"cis\": \"{#script_1[*].result}\" }")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{\"ticket\":7,\"round\":0}", "{\"ticket\":8,\"round\":1}", "{\"ticket\":9,\"round\":2}",
				"{\"cis\":[\"CI 7\",\"CI 8\",\"CI 9\"]}");
		assertEquals(List.of("run-started loop_1 script_1 script_2", "node-started loop_1", "loop-has-rounds loop_1 3",
				"node-started script_1 loop_1[0]", "node-ended script_1 done null loop_1[0]",
				"round-ended loop_1 loop_1[0]", "node-started script_1 loop_1[1]",
				"node-ended script_1 done null loop_1[1]", "round-ended loop_1 loop_1[1]",
				"node-started script_1 loop_1[2]", "node-ended script_1 done null loop_1[2]",
				"round-ended loop_1 loop_1[2]", "node-ended loop_1 done null", "node-started script_2",
				"node-ended script_2 done null"), reports.steps());
	}

	@Test
	void startGivesEachInnerRoundItsTwoElementsWhenALoopIsInALoop() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Loop("loop_2", List.of(new Script("script_1"))))))
			.withVariable("cis", valueOf("""
					[ { "name": "srv1", "ports": [ "eth0", "eth1" ] }, { "name": "srv2", "ports": [ "eth2" ] } ]"""))
			.withNode("loop_1", aLoop("{#global.cis}"))
			.withNode("loop_2", aLoop("{#loop_1.item.$.ports}"))
			.withNode("script_1", aScript("""
					{ "ci": "{#loop_1.item.$.name}", "port": "{#loop_2.item.$}",
					  "place": "{#loop_1.index}/{#loop_2.index}" }""")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{\"ci\":\"srv1\",\"port\":\"eth0\",\"place\":\"0/0\"}",
				"{\"ci\":\"srv1\",\"port\":\"eth1\",\"place\":\"0/1\"}",
				"{\"ci\":\"srv2\",\"port\":\"eth2\",\"place\":\"1/0\"}");
	}

	@Test
	void startSelectsTheBranchOfEachRoundWhenAnIfWithAnExpressionIsInALoop() throws Exception {
		start(aLoopWithAnIf(anIf("{#loop_1.item.$} == 'open'")), FakeRunScriptEngine.returning("null"));

		assertEquals(COMPLETED, singleEnd());
		assertTheBranchOfEachRound();
	}

	@Test
	void startSelectsTheBranchOfEachRoundWhenAnIfWithAScriptIsInALoop() throws Exception {
		FakeRunScriptEngine engine = returningInTurn("true", "null", "false", "null");

		start(aLoopWithAnIf("""
				{ "type": "if", "condition": { "$oc_script": {
				  "inputs": { "state": "{#loop_1.item.$}" }, "code": "return state === 'open';" } } }"""), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{\"state\":\"open\"}", "{}", "{\"state\":\"closed\"}", "{}");
		assertTheBranchOfEachRound();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "null" })
	void startExecutesTheNextEntryWithoutARoundWhenTheListIsEmptyOrNull(String tickets) throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Script("script_1"))), new Script("script_2"))
			.withVariable("tickets", valueOf(tickets))
			.withNode("loop_1", aLoop("{#global.tickets}"))
			.withNode("script_2", aScript("{ \"cis\": \"{#script_1[*].result}\" }")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{\"cis\":[]}");
		assertEquals(List.of("run-started loop_1 script_1 script_2", "node-started loop_1", "loop-has-rounds loop_1 0",
				"node-ended loop_1 done null", "node-started script_2", "node-ended script_2 done null"),
				reports.steps());
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(quoteCharacter = '"', nullValues = "null", value = {
			"{#webhook.body.$.tickets}, missing-value, no-part", "'hidden4711', wrong-result, null" })
	void startFailsTheLoopWithTheErrorOfItsListBeforeTheFirstRoundWhenTheItemsHaveNoList(String items, String code,
			String reason) throws Exception {
		start(WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Script("script_1"))), new Script("script_2"))
			.withNode("loop_1", aLoop(items)), FakeRunScriptEngine.returning("null"));

		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "loop_1 /draft/nodes/loop_1/items " + code);
		assertEquals(0, end.errors().getFirst().position());
		assertEquals(reason, end.errors().getFirst().reason());
		assertEquals(List.of("run-started loop_1 script_1 script_2", "node-started loop_1",
				"node-ended loop_1 failed null"), reports.steps());
	}

	@Test
	void startStartsNoNewRoundWhenTheElementOfTheSecondRoundHasNotTheFieldThatANodeReads() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(WorkflowFixture.withOrder(new Loop("loop_1", List.of(new Script("script_1"))), new Script("script_2"))
			.withVariable("tickets", valueOf("[ { \"id\": 7 }, { \"name\": \"hidden4711\" }, { \"id\": 9 } ]"))
			.withNode("loop_1", aLoop("{#global.tickets}"))
			.withNode("script_1", aScript("{ \"ticket\": \"{#loop_1.item.$.id}\" }")), engine);

		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "script_1 /draft/nodes/script_1/inputs/ticket missing-value");
		assertInputs(engine, "{\"ticket\":7}");
		assertEquals(List.of("run-started loop_1 script_1 script_2", "node-started loop_1", "loop-has-rounds loop_1 3",
				"node-started script_1 loop_1[0]", "node-ended script_1 done null loop_1[0]",
				"round-ended loop_1 loop_1[0]", "node-started script_1 loop_1[1]",
				"node-ended script_1 failed null loop_1[1]", "node-ended loop_1 stopped null"), reports.steps());
	}

	@Test
	void startExecutesTheNextEntryAndEachOtherRoundWhenTheFailedRequestsInALoopHaveContinue() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("createCI_1"), new Script("script_1"))), new Script("script_2"))
			.withVariable("titles", valueOf("[ \"Printer\", \"Screen\" ]"))
			.withNode("loop_1", aLoop("{#global.titles}"))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "http://127.0.0.1:1/objects", "onError": "continue",
					  "request": { "body": { "title": "{#loop_1.item.$}" } } }""")
			.withNode("script_1", aScript("{ \"title\": \"{#loop_1.item.$}\", \"failed\": \"{#createCI_1.failed}\" }"))
			.withNode("script_2", aScript("{ \"titles\": \"{#createCI_1[*].rq.body.$.title}\" }")), engine);

		RunEndReport end = singleEnd();
		assertEquals(List.of(), end.errors());
		assertErrors(end.acceptedErrors(), "createCI_1 /draft/nodes/createCI_1 no-connection",
				"createCI_1 /draft/nodes/createCI_1 no-connection");
		assertEquals(List.of(List.of(0), List.of(1)),
				end.acceptedErrors().stream().map(ReportedError::rounds).toList());
		assertEquals(RunEndState.COMPLETED, end.state());
		assertInputs(engine, "{\"title\":\"Printer\",\"failed\":true}", "{\"title\":\"Screen\",\"failed\":true}",
				"{\"titles\":[\"Printer\",\"Screen\"]}");
	}

	/** Each script reads the global variable, so a missing or a second end of the reads of a LOOP is an internal error. */
	@Test
	void startCompletesTheRunWhenALoopIsInABranchThatDoesNotExecuteAlsoInARoundOfAnotherLoop() throws Exception {
		String readsTheLimit = aScript("{ \"limit\": \"{#global.limit}\" }");
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(WorkflowFixture
			.withOrder(new If("if_1", List.of(), List.of(new Loop("loop_1", List.of(new Script("script_1"))))),
					new Loop("loop_2",
							List.of(new If("if_2", List.of(), List.of(new Loop("loop_3", List.of(new Script("script_2"))))))),
					new Script("script_3"))
			.withVariable("limit", 5)
			.withNode("if_1", anIf("{#global.limit} == 5"))
			.withNode("loop_1", aLoop("[{#global.limit}]"))
			.withNode("script_1", readsTheLimit)
			.withNode("loop_2", aLoop("[5, 6, 5]"))
			.withNode("if_2", anIf("{#loop_2.item.$} == {#global.limit}"))
			.withNode("loop_3", aLoop("[{#global.limit}, {#loop_2.item.$}]"))
			.withNode("script_2", aScript("{ \"item\": \"{#loop_3.item.$}\", \"limit\": \"{#global.limit}\" }"))
			.withNode("script_3", readsTheLimit), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{\"item\":5,\"limit\":5}", "{\"item\":6,\"limit\":5}", "{\"limit\":5}");
	}

	/** The node continues after its failure and is the last one, so no later entry shows that the stop prevented work. */
	@ParameterizedTest(name = "the user stops the run during the wait: {0}")
	@ValueSource(booleans = { true, false })
	void walkGivesStoppedWithTheErrorOfTheLastTryWhenTheUserStopsTheRunBeforeTheNextTryOfTheLastNode(
			boolean duringTheWait) {
		StopSign stop = new StopSign();

		FlowEnd end = walkThroughANodeWithARepeat(stop, duringTheWait, stop::stopByUser);

		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of(), end.errors());
		assertTheNodeHasTheErrorOfItsLastTry(end);
	}

	@ParameterizedTest(name = "the longest run time ends during the wait: {0}")
	@ValueSource(booleans = { true, false })
	void walkGivesRunTooLongAndTheErrorOfTheLastTryWhenTheLongestRunTimeEndsBeforeTheNextTryOfTheLastNode(
			boolean duringTheWait) {
		StopSign stop = new StopSign();
		stop.stopAfter(new LongestRunTime(clock, Duration.ofSeconds(40), Duration.ZERO));

		FlowEnd end = walkThroughANodeWithARepeat(stop, duringTheWait,
				() -> clock.moveTo(Instant.parse("2030-01-02T02:00:41Z")));

		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null run-too-long");
		assertTheNodeHasTheErrorOfItsLastTry(end);
	}

	/** The event comes directly before the wait of the flow or directly after it, so its moment is sure. */
	private FlowEnd walkThroughANodeWithARepeat(StopSign stop, boolean duringTheWait, Runnable event) {
		NodeAction action = NodeFixture.actionWith(EVALUATION_THREADS);
		PreparedNode node = NodeFixture.preparedOperation(action,
				NodeFixture.withRetry(NodeFixture.node("createCI_1", post("{}")), new NodeRetry(3, Duration.ofMillis(1))));
		List<OrderEntry> order = List.of(new Step("createCI_1"));
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS,
				RunStartFixture.aStart(Map.of("createCI_1", List.of())).withOrder(order).build())) {
			NodeExecution nodes = new RequestNodes(action,
					Map.of("createCI_1", new ReadyNode(node, null, FakeNodeSecrets.none(), OnError.CONTINUE)),
					Optional.empty(), data, stop.ofTheRequests());
			NodeExecution withTheEvent = (alias, rounds, wait, turn) -> nodes.execute(alias, rounds, length -> {
				if (duringTheWait) {
					event.run();
					return wait.beforeTheNextTry(length);
				}
				boolean theRunGoesOn = wait.beforeTheNextTry(length);
				event.run();
				return theRunGoesOn;
			}, turn);
			return new Flow(SealedJobMessages.RUN, withTheEvent, new FakeConditions(), new FakeLoops(), reports, threads,
					stop, FlowFixture.NO_CONNECTORS)
				.walk(order);
		}
	}

	private void assertTheNodeHasTheErrorOfItsLastTry(FlowEnd end) {
		assertErrors(end.acceptedErrors(), "createCI_1 /draft/nodes/createCI_1 no-connection");
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed null"), reports.steps());
	}

	@Test
	void startGivesANodeTheValuesOfTheQueryTheHeadersAndTheBodyWhenTheJobMessageHasStartData() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");
		RunStartData call = new RunStartData(
				Map.of("host", List.of("srv1"), "tag", List.of("a", "b"), "count", List.of("5")),
				Map.of("X-Event", List.of("ticket-created"), "content-type", List.of("application/json")), """
						{ "ticket": { "id": 4711, "urgent": true, "team": null, "labels": [ "Größe", 1.50 ] } }""");

		start(WorkflowFixture.withOrder(new Script("script_1")).withStartData(call).withNode("script_1", aScript("""
				{ "host": "{#webhook.query.$.host}", "tags": "{#webhook.query.$.tag}",
				  "second": "{#webhook.query.$.tag[1]}", "count": "{#webhook.query.$.count}",
				  "event": "{#webhook.header.$.x-event}", "id": "{#webhook.body.$.ticket.id}",
				  "urgent": "{#webhook.body.$.ticket.urgent}", "team": "{#webhook.body.$.ticket.team}",
				  "labels": "{#webhook.body.$.ticket.labels}", "all": "{#webhook.body}" }""")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, """
				{ "host": "srv1", "tags": [ "a", "b" ], "second": "b", "count": "5", "event": "ticket-created",
				  "id": 4711, "urgent": true, "team": null, "labels": [ "Größe", 1.50 ],
				  "all": { "ticket": { "id": 4711, "urgent": true, "team": null, "labels": [ "Größe", 1.50 ] } } }""");
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(quoteCharacter = '\'', value = { "text/plain, {\"id\": 5}", "application/json, {\"id\": ",
			"application/x-www-form-urlencoded, ticket=4711&text=a%20b" })
	void startGivesTheFullBodyAsATextWhenItsMediaTypeIsNotJsonOrItIsNotCorrectJson(String mediaType, String body)
			throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(aRunThatReadsTheFullBody(new RunStartData(Map.of(), Map.of("Content-Type", List.of(mediaType)), body)),
				engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{ \"all\": \"" + body.replace("\"", "\\\"") + "\" }");
	}

	@Test
	void startGivesTheFullBodyAsATextWhenTheCallHasNoMediaType() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(aRunThatReadsTheFullBody(new RunStartData(Map.of(), Map.of(), "[ 1, 2 ]")), engine);

		assertEquals(COMPLETED, singleEnd());
		assertInputs(engine, "{ \"all\": \"[ 1, 2 ]\" }");
	}

	@Test
	void startFailsTheNodeWithTheReasonOfEachMissingValueWhenTheCallHasNoneOfThem() throws Exception {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("null");

		start(WorkflowFixture.withOrder(new Script("script_1"))
			.withStartData(new RunStartData(Map.of("host", List.of("srv1")), Map.of("X-Event", List.of("created")), ""))
			.withNode("script_1", aScript("""
					{ "port": "{#webhook.query.$.port}", "token": "{#webhook.header.$.Authorization}",
					  "title": "{#webhook.body.$.title}" }""")), engine);

		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(Set.of("/draft/nodes/script_1/inputs/port missing-value no-place",
				"/draft/nodes/script_1/inputs/token missing-value no-place",
				"/draft/nodes/script_1/inputs/title missing-value no-part"),
				end.errors()
					.stream()
					.map(error -> error.path() + " " + error.code() + " " + error.reason())
					.collect(Collectors.toSet()));
		assertInputs(engine);
	}

	private static WorkflowFixture aRunThatReadsTheFullBody(RunStartData call) {
		return WorkflowFixture.withOrder(new Script("script_1"))
			.withStartData(call)
			.withNode("script_1", aScript("{ \"all\": \"{#webhook.body}\" }"));
	}

	private static WorkflowFixture aLoopWithAnIf(String decision) {
		return WorkflowFixture
			.withOrder(new Loop("loop_1",
					List.of(new If("if_1", List.of(new Script("script_1")), List.of(new Script("script_2"))))))
			.withNode("loop_1", aLoop("['open', 'closed']"))
			.withNode("if_1", decision);
	}

	private void assertTheBranchOfEachRound() {
		assertEquals(List.of("run-started loop_1 if_1 script_1 script_2", "node-started loop_1",
				"loop-has-rounds loop_1 2", "node-started if_1 loop_1[0]", "node-ended if_1 done null then loop_1[0]",
				"node-started script_1 loop_1[0]", "node-ended script_1 done null loop_1[0]",
				"round-ended loop_1 loop_1[0]", "node-started if_1 loop_1[1]", "node-ended if_1 done null else loop_1[1]",
				"node-started script_2 loop_1[1]", "node-ended script_2 done null loop_1[1]",
				"round-ended loop_1 loop_1[1]", "node-ended loop_1 done null"), reports.steps());
	}

	private static void assertInputs(FakeRunScriptEngine engine, String... expected) {
		assertEquals(Stream.of(expected).map(JsonFixture::valueOf).toList(),
				engine.runs().stream().map(run -> valueOf(run.inputs())).toList());
	}

	private static FakeRunScriptEngine returningInTurn(String... results) {
		Iterator<String> next = List.of(results).iterator();
		return FakeRunScriptEngine.thatRuns(_ -> new ScriptOutcome.Returned(next.next()));
	}

	private static String aLoop(String items) {
		return "{ \"type\": \"loop\", \"items\": \"" + items + "\" }";
	}

	private static String aScript(String inputs) {
		return "{ \"type\": \"script\", \"code\": \"return 5;\", \"inputs\": " + inputs + " }";
	}

	/** 2 nodes in sequence. The first one reads 2 fields of the body of a webhook, which did not start the run. */
	private static JobMessage aRunWithoutItsStartData() {
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("notify_1"))
			.withNode("createCI_1", post("""
					{ "body": { "title": "Ticket {#webhook.body.$.title}", "team": "{#webhook.body.$.team}" } }"""))
			.withNode("notify_1", post("""
					{ "body": { "text": "A new CI" } }"""))
			.jobMessage();
	}

	/** @param request the field {@code request} of the node, as JSON */
	private static String post(String request) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"http://127.0.0.1:1/objects\", \"request\": "
				+ request + " }";
	}

	/** @param condition an expression without a character that JSON escapes */
	private static String anIf(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	/** Starts the run before its latest start time, and waits for the end of its threads. */
	private void start(WorkflowFixture workflow) throws InterruptedException {
		intake().start(core.seal(workflow.jobMessage()));
		threads.runToTheEnd();
	}

	private void start(WorkflowFixture workflow, FakeRunScriptEngine engine) throws InterruptedException {
		intake(Optional.of(engine)).start(core.seal(workflow.jobMessage()));
		threads.runToTheEnd();
	}

	private void assertTheStepsOfARunWithoutItsStartData() {
		assertEquals(List.of("run-started createCI_1 notify_1", "node-started createCI_1",
				"node-ended createCI_1 failed null"), reports.steps());
		assertEquals(Set.of(SealedJobMessages.RUN), reports.runsOfTheSteps());
	}

	/** The only report has each node and 1 internal error, which shows no text of its cause, and no node started. */
	private void assertOnlyAnInternalErrorBeforeTheFirstNode() {
		RunEndReport end = singleEnd();
		assertEquals(SealedJobMessages.RUN, end.run());
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("createCI_1", "notify_1"), end.nodes().stream().sorted().toList());
		assertEquals(List.of("internal-error"), end.errors().stream().map(ReportedError::code).toList());
		ReportedError error = end.errors().getFirst();
		assertFalse(error.errorId() == null || error.errorId().isBlank(), "no error ID in " + error);
		assertFalse(error.message() == null || error.message().isBlank(), "no message in " + error);
		assertFalse(error.toString().contains(NodeAssertions.HIDDEN), "a value of the run in " + error);
		assertEquals(List.of(), reports.steps(), "a report of a node or of a start");
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

	private RunIntake intake() {
		return intake(Optional.empty());
	}

	private RunIntake intake(Optional<RunScriptEngine> engine) {
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), engine), execution, threads);
	}

}
