package io.opencelium.execution.engine.intake;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.assertion.NodeAssertions;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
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
 * </ul>
 * A run without a webhook has no start data, so a reference to the body of the webhook has no value. No request goes out,
 * and no server listens at the address of the nodes.
 */
class RunExecutionTest {

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	/** 1 hour before the latest start time of the run. */
	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final RunExecution execution = new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS),
			EVALUATION_THREADS, CalculationFixture.calculation());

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
		return new RunIntake(new JobMessageOpen(core.keys()), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS), Optional.empty()), execution, threads);
	}

}
