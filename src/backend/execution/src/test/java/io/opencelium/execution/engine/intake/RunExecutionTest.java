package io.opencelium.execution.engine.intake;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.assertion.NodeAssertions;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A run with only {@code request} nodes executes on its own thread, and each change of it gives a report: the start of the
 * run with the alias of each node, the start and the end of each node, and the end of the run.
 * <ul>
 * <li>A node whose fields have no value in the run sends nothing. The run is failed with each error of the node, and no
 * later node starts.</li>
 * <li>An exception or a fault of the JVM before the first node is an internal error. The run is failed with
 * {@code internal-error} and an error ID, and no node starts. The report of the end is then the only one, so it has the
 * alias of each node.</li>
 * <li>A run that gets its thread at its latest start time or later sends nothing and gives no report.</li>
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
			EVALUATION_THREADS);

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
	void startSendsNothingAndGivesNoReportWhenTheLatestStartTimeComesBeforeTheFlow() throws Exception {
		intake().start(core.seal(aRunWithoutItsStartData()));
		clock.moveTo(Instant.parse("2030-01-02T03:00:00Z"));

		threads.runToTheEnd();

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		assertEquals(List.of(), reports.ended(), "the reports of an end");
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
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS)), execution, threads);
	}

}
