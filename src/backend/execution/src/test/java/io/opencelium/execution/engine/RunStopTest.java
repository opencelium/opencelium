package io.opencelium.execution.engine;

import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.intake.RunExecution;
import io.opencelium.execution.engine.intake.RunIntake;
import io.opencelium.execution.engine.intake.RunPreparation;
import io.opencelium.execution.engine.intake.UsedRunTimes;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.LargeCalculation;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An OpenCelium user stops a run.
 * <ul>
 * <li>No new node starts, and an open node gets its usual result. The run is stopped after the end of its open nodes.</li>
 * <li>A run that waits for its thread or for its first node starts no node.</li>
 * <li>A node that started before the stop sends no request after it, and the node is stopped. This applies also to a node
 * whose calculation waits for memory, to the condition of an IF, and after an error in another branch.</li>
 * <li>The first reason gives the end state, and the run also has each error after it. When the stop prevents nothing, the
 * run has the state of its usual end.</li>
 * <li>A stop of a run that the engine does not have, or not any more, changes nothing.</li>
 * </ul>
 * In the tests of the flow, a fake executes the nodes and holds them until the test lets them end. In the tests of the run
 * intake, no server listens at the address of the nodes, so a request gives the error {@code no-connection}.
 */
@Timeout(60)
class RunStopTest {

	/**
	 * <pre>
	 * parallel_1    branch 0: notify_1, archive_1    branch 1: closeTicket_1, countTicket_1
	 * sendReport_1
	 * </pre>
	 */
	private static final List<OrderEntry> ORDER = List.of(
			new Parallel("parallel_1",
					List.of(List.of(new Step("notify_1"), new Step("archive_1")),
							List.of(new Step("closeTicket_1"), new Step("countTicket_1")))),
			new Step("sendReport_1"));

	/** The run ID of a run that the engine never got. */
	private static final String ANOTHER_RUN = "00000000000000000000000000000001";

	/** No server listens there. */
	private static final String NODE = NodeFixture.getOf("http://127.0.0.1:1/objects");

	/** The calculations of a process with this heap share 100 MB, and 1 calculation can have most of it. */
	private static final long HEAP = 400L * MB;

	private static final long LONGEST_WAIT_SECONDS = 10;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final FlowFixture flow = new FlowFixture();

	private final StopSign stop = flow.stopSign();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void walkStartsNoNodeWhenTheStopComesBeforeTheFirstNode() throws Exception {
		stop.stopByUser();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of()), flow.walk(ORDER));

		assertEquals(List.of(), flow.steps(), "the reports of the nodes");
	}

	@Test
	void walkLetsBothOpenNodesEndAndStartsNoLaterNodeWhenTheStopComesDuringThem() throws Exception {
		StopPoint first = flow.nodes().hold("notify_1");
		StopPoint last = flow.nodes().hold("closeTicket_1");

		flow.start(ORDER);
		flow.awaitOpen(first, last);
		stop.stopByUser();
		first.letItGoOnToItsEnd();
		flow.awaitTheWait();
		last.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of()), flow.end());
		assertEquals(List.of("node-ended notify_1 done 200", "node-ended closeTicket_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesStoppedWithTheErrorWhenAnOpenNodeFailsAfterTheStop() throws Exception {
		StopPoint open = holdTheFailing("notify_1");

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(open);
		stop.stopByUser();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode404("notify_1"))), flow.end());
		assertEquals(List.of("node-ended notify_1 failed 404"), flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesFailedWithTheErrorWhenTheStopComesAfterTheError() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1");
		StopPoint failing = holdTheFailing("closeTicket_1");

		flow.start(ORDER);
		flow.awaitOpen(open, failing);
		failing.letItGoOnToItsEnd();
		stop.stopByUser();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesCompletedWhenTheStopComesDuringTheLastNode() throws Exception {
		StopPoint last = flow.nodes().hold("archive_1");

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(last);
		stop.stopByUser();
		last.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), flow.end());
		assertEquals(List.of("node-ended archive_1 done 200"), flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesFailedWhenTheStopComesDuringTheLastNodeAndThisNodeFails() throws Exception {
		StopPoint last = holdTheFailing("archive_1");

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(last);
		stop.stopByUser();
		last.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("archive_1"))), flow.end());
		assertEquals(List.of("node-ended archive_1 failed 404"), flow.stepsAfterTheOpenPoints());
	}

	/** The engine accepted the job message, and the thread of the run did no work yet. */
	@Test
	void stopGivesOnlyTheStoppedRunWithEachNodeWhenTheRunWaitsForItsThread() throws Exception {
		RunIntake intake = intake(CalculationFixture.calculation(), threads);
		intake.start(core.seal(aSequence().jobMessage()));

		intake.stop(RUN);
		threads.runToTheEnd();

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		RunEndReport end = singleEnd();
		assertEquals(RUN, end.run());
		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of(), end.errors());
		assertEquals(List.of("createCI_1", "notify_1"), end.nodes().stream().sorted().toList());
	}

	/** The stop comes with the report of the start of the node, and this report comes before the first request. */
	@Test
	void stopGivesAStoppedNodeAndNoRequestWhenTheNodeStartedAndSentNothingYet() throws Exception {
		RunIntake intake = intake(CalculationFixture.calculation(), threads);
		reports.atTheStartOfTheNode("createCI_1", () -> intake.stop(RUN));

		intake.start(core.seal(aSequence().jobMessage()));
		threads.runToTheEnd();

		assertTheFirstNodeIsStopped();
	}

	/** No entry comes after the node, so only the request of the node shows that the stop prevented something. */
	@Test
	void stopGivesAStoppedRunWhenTheNodeThatSentNothingYetIsTheLastEntry() throws Exception {
		RunIntake intake = intake(CalculationFixture.calculation(), threads);
		reports.atTheStartOfTheNode("createCI_1", () -> intake.stop(RUN));

		intake.start(core.seal(WorkflowFixture.withOrder(new Step("createCI_1")).withNode("createCI_1", NODE).jobMessage()));
		threads.runToTheEnd();

		assertEquals(List.of("run-started createCI_1", "node-started createCI_1", "node-ended createCI_1 stopped null"),
				reports.steps());
		assertEquals(new RunEndReport(RUN, RunEndState.STOPPED, List.of(), List.of()), singleEnd());
	}

	@Test
	void stopEndsTheWaitForMemoryAndGivesAStoppedNodeWhenAFieldOfTheNodeIsCalculated() throws Exception {
		stopDuringTheWaitForMemory("createCI_1", aSequence().withNode("createCI_1", """
				{ "type": "request", "method": "POST", "url": "http://127.0.0.1:1/objects",
				  "request": { "body": { "large": { "$oc_expr": "{#global.large} exists" } } } }"""));

		assertTheFirstNodeIsStopped();
	}

	/** The stop comes before the division of the list, so nobody knows the number of the requests. */
	@Test
	void stopGivesAStoppedNodeWithoutTheNumbersOfItsRequestsWhenAFieldOfADividedNodeIsCalculated() throws Exception {
		stopDuringTheWaitForMemory("createCI_1", aSequence().withVariable("tickets", List.of(1, 2, 3))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "http://127.0.0.1:1/objects",
					  "split": { "list": "$.tickets", "maxItems": 1 },
					  "request": { "body": { "tickets": "{#global.tickets}",
					                         "large": { "$oc_expr": "{#global.large} exists" } } } }"""));

		assertTheFirstNodeIsStopped();
	}

	/** Without the stop, the condition is {@code true}. A stopped IF has no branch. */
	@Test
	void stopEndsTheWaitForMemoryAndGivesAStoppedIfWithoutABranchWhenItsConditionIsCalculated() throws Exception {
		stopDuringTheWaitForMemory("if_1",
				WorkflowFixture.withOrder(new If("if_1", List.of(new Step("notify_1")), List.of()))
					.withNode("if_1", """
							{ "type": "if", "condition": "{#global.large} exists" }""")
					.withNode("notify_1", NODE));

		assertEquals(List.of("run-started if_1 notify_1", "node-started if_1", "node-ended if_1 stopped null"),
				reports.steps());
		assertEquals(new RunEndReport(RUN, RunEndState.STOPPED, List.of(), List.of()), singleEnd());
	}

	/**
	 * The stop procedure is the same for each reason. The node {@code notify_1} started before the error in the other branch,
	 * and it goes on after the error.
	 */
	@Test
	void startGivesAStoppedNodeAndNoRequestWhenAnotherBranchFailsBeforeTheRequestOfTheNode() throws Exception {
		StopPoint started = new StopPoint();
		reports.atTheStartOfTheNode("notify_1", started);
		reports.atTheStartOfTheNode("closeTicket_1", started::awaitTheThread);
		intake(CalculationFixture.calculation(), threads).start(core.seal(WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(new Step("notify_1")), List.of(new Step("closeTicket_1")))))
			.withNode("notify_1", NODE)
			.withRequestBody("closeTicket_1", "{ \"title\": \"{#webhook.body.$.title}\" }")
			.jobMessage()));

		RunningCall<Object> run = RunningCall.start(() -> {
			threads.runToTheEnd();
			return null;
		});
		awaitTheStep("node-ended closeTicket_1 failed null");
		started.letItGoOn();
		run.result();

		assertEquals(
				List.of("run-started parallel_1 notify_1 closeTicket_1", "node-started parallel_1",
						"node-ended parallel_1 done null", "node-started closeTicket_1",
						"node-ended closeTicket_1 failed null", "node-started notify_1", "node-ended notify_1 stopped null"),
				reports.steps());
		RunEndReport end = singleEnd();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "closeTicket_1 /draft/nodes/closeTicket_1/request/body/title missing-value");
	}

	@Test
	void stopChangesNothingWhenTheEngineHasOnlyAnotherRun() throws Exception {
		RunIntake intake = intake(CalculationFixture.calculation(), threads);
		intake.start(core.seal(aRunWithoutARequest().jobMessage()));

		intake.stop(ANOTHER_RUN);
		threads.runToTheEnd();

		assertCompletedOneTime();
	}

	@Test
	void stopChangesNothingWhenTheRunEnded() throws Exception {
		RunIntake intake = intake(CalculationFixture.calculation(), threads);
		intake.start(core.seal(aRunWithoutARequest().jobMessage()));
		threads.runToTheEnd();

		intake.stop(RUN);

		assertCompletedOneTime();
	}

	/**
	 * Stops the run while a calculation of the node waits for memory, and returns after the end of the run. Another
	 * calculation of the process has the memory, and it keeps the memory until the end of the run.
	 *
	 * @param alias    the first node of the run, which reads the global variable {@code large}
	 * @param workflow a workflow without this global variable
	 */
	private void stopDuringTheWaitForMemory(String alias, WorkflowFixture workflow) throws Exception {
		Calculation calculation = new Calculation(System::nanoTime, HEAP);
		LargeCalculation other = LargeCalculation.start(calculation, 70, CalculationFixture.DEFAULT_LIMITS)
			.untilItHasMemory();
		AtomicReference<Runnable> workOfTheRun = new AtomicReference<>();
		RunIntake intake = intake(calculation, work -> {
			workOfTheRun.set(work);
			return Thread.ofVirtual().unstarted(() -> {
			});
		});
		intake.start(core.seal(workflow.withVariable("large", LargeCalculation.valueOfMb(2)).jobMessage()));
		RunningCall<Object> run = RunningCall.start(Executors.callable(workOfTheRun.get()));
		awaitTheStep("node-started " + alias);
		run.untilItWaits();

		intake.stop(RUN);
		run.result();
		other.letItEnd();
	}

	/** The point holds the node open, and the node then fails with the status code 404. */
	private StopPoint holdTheFailing(String alias) {
		return flow.nodes().hold(alias, () -> new NodeOutcome.Failed(404, List.of(statusCode404(alias))));
	}

	/** 2 nodes in sequence without a reference. */
	private static WorkflowFixture aSequence() {
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("notify_1"))
			.withNode("createCI_1", NODE)
			.withNode("notify_1", NODE);
	}

	/** The only entry is an IF without a node in its 2 branches. */
	private static WorkflowFixture aRunWithoutARequest() {
		return WorkflowFixture.withOrder(new If("if_1", List.of(), List.of()));
	}

	/** The run of {@link #aSequence()} started. It is stopped without an error, and the second node did not start. */
	private void assertTheFirstNodeIsStopped() {
		assertEquals(List.of("run-started createCI_1 notify_1", "node-started createCI_1",
				"node-ended createCI_1 stopped null"), reports.steps());
		assertEquals(new RunEndReport(RUN, RunEndState.STOPPED, List.of(), List.of()), singleEnd());
	}

	private void assertCompletedOneTime() {
		assertEquals(List.of("run-started if_1", "node-started if_1", "node-ended if_1 done null then"), reports.steps());
		assertEquals(new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of()), singleEnd());
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

	/** Returns when the engine reported the step. */
	private void awaitTheStep(String step) {
		long start = System.nanoTime();
		while (!reports.steps().contains(step)) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					() -> "no report \"" + step + "\" in " + reports.steps());
			Thread.onSpinWait();
		}
	}

	/** The engine 1 hour before the latest start time of the run. */
	private RunIntake intake(Calculation calculation, ThreadFactory threadsOfTheRun) {
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports,
				Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneOffset.UTC),
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS, calculation), Optional.empty()),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS, calculation), EVALUATION_THREADS, calculation,
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threadsOfTheRun);
	}

}
