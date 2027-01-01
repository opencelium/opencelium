package io.opencelium.execution.engine;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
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
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.engine.ProcessStopReason.DATABASE_LOST;
import static io.opencelium.execution.engine.ProcessStopReason.PROCESS_ENDED;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The application around the engine stops the open runs of its process, because the process ends or because the database
 * does not answer.
 * <ul>
 * <li>The stop procedure is the one of each other reason: no new node starts, and an open node gets its usual result. The
 * run is failed with {@code process-ended} or {@code database-lost}, and it also has each error after it.</li>
 * <li>The first reason gives the end state. A later reason of the process adds no error for the full run, and a stop that
 * prevents nothing does not change the usual end.</li>
 * <li>At the end of the process, the call waits for the open nodes, but 30 seconds at the longest. After this time, it ends
 * a run that is still open.</li>
 * <li>After the loss of the database, the call does not wait. The run ends with its last request, also later than 30
 * seconds.</li>
 * <li>A run that waits for its start sends nothing, and it is failed with the reason too. Its application knows only from
 * this report that the run is over.</li>
 * <li>The call stops only the runs that the application selects.</li>
 * </ul>
 * In the tests of the flow, a fake executes the nodes. In the tests of the run intake, the report of the start of a node
 * holds the node open, and no server listens at its address.
 */
@Timeout(60)
class OpenRunsStopTest {

	/**
	 * <pre>
	 * parallel_1    branch 0: notify_1, archive_1    branch 1: closeTicket_1
	 * sendReport_1
	 * </pre>
	 */
	private static final List<OrderEntry> ORDER = List.of(
			new Parallel("parallel_1",
					List.of(List.of(new Step("notify_1"), new Step("archive_1")), List.of(new Step("closeTicket_1")))),
			new Step("sendReport_1"));

	private static final String ANOTHER_RUN = "00000000000000000000000000000001";

	/** No server listens there. */
	private static final String NODE = NodeFixture.getOf("http://127.0.0.1:1/objects");

	/** 1 hour before the latest start time of each run. */
	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/** In real time. A call that ended its wait too early ends in this time. */
	private static final Duration LOOK_AT_AN_OPEN_CALL = Duration.ofSeconds(2);

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final FlowFixture flow = new FlowFixture();

	private final StopSign stop = flow.stopSign();

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final HeldThreads threads = new HeldThreads();

	private final MovedClock clock = new MovedClock(NOW);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "PROCESS_ENDED, process-ended", "DATABASE_LOST, database-lost" })
	void walkLetsTheOpenNodesEndAndGivesFailedWithTheReasonWhenTheProcessStopsTheRunDuringThem(ProcessStopReason reason,
			String code) throws Exception {
		StopPoint first = flow.nodes().hold("notify_1");
		StopPoint last = flow.nodes().hold("closeTicket_1");

		flow.start(ORDER);
		flow.awaitOpen(first, last);
		stop.stopByProcess(reason);
		first.letItGoOnToItsEnd();
		flow.awaitTheWait();
		last.letItGoOn();

		FlowEnd end = flow.end();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null " + code);
		assertEquals(List.of("node-ended notify_1 done 200", "node-ended closeTicket_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesTheReasonAndThenTheErrorOfTheNodeWhenAnOpenNodeFailsAfterTheStopOfTheProcess() throws Exception {
		StopPoint open = flow.nodes()
			.hold("notify_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("notify_1"))));

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(open);
		stop.stopByProcess(PROCESS_ENDED);
		open.letItGoOn();

		FlowEnd end = flow.end();
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("process-ended", "status-code"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(statusCode404("notify_1"), end.errors().getLast());
		assertEquals(List.of("node-ended notify_1 failed 404"), flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesStoppedWithoutAnErrorWhenAnOpenCeliumUserStoppedTheRunBeforeTheProcess() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1");

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(open);
		stop.stopByUser();
		stop.stopByProcess(PROCESS_ENDED);
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of()), flow.end());
		assertEquals(List.of("node-ended notify_1 done 200"), flow.stepsAfterTheOpenPoints());
	}

	/** The process stops the run while the node of the other branch is open. */
	@Test
	void walkGivesFailedWithOnlyTheErrorOfTheNodeWhenANodeFailedBeforeTheStopOfTheProcess() throws Exception {
		StopPoint failing = flow.nodes()
			.hold("closeTicket_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("closeTicket_1"))));
		StopPoint open = flow.nodes().hold("notify_1");

		flow.start(ORDER);
		flow.awaitOpen(failing, open);
		failing.letItGoOnToItsEnd();
		stop.stopByProcess(PROCESS_ENDED);
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesCompletedWithoutAnErrorWhenTheProcessStopsTheRunDuringItsLastNode() throws Exception {
		StopPoint last = flow.nodes().hold("archive_1");

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(last);
		stop.stopByProcess(PROCESS_ENDED);
		last.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), flow.end());
	}

	/** The clock moves only 29 seconds, so only the end of the node ends the call. */
	@Test
	void stopOpenRunsWaitsForTheOpenNodeAndReportsTheFailedRunWhenTheNodeEndsAfter29Seconds() throws Exception {
		StopPoint open = holdTheStartOf("createCI_1");
		RunIntake intake = intake();
		intake.start(core.seal(aSequence()));
		RunningCall<Object> run = letTheRunsGoOn();
		open.awaitTheThread();

		RunningCall<Object> stopping = stopOpenRuns(intake);
		assertStaysOpenAt29Seconds(stopping);
		open.letItGoOn();
		stopping.result();

		RunEndReport end = singleEndOf(RUN);
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null process-ended");
		run.result();
		assertEquals(List.of("run-started createCI_1 notify_1", "node-started createCI_1",
				"node-ended createCI_1 stopped null"), reports.steps());
	}

	/** The node ends after the call, as a request whose response comes late. The run has only 1 end. */
	@Test
	void stopOpenRunsEndsAndReportsTheFailedRunOneTimeWhenTheNodeIsStillOpenAfter30Seconds() throws Exception {
		StopPoint open = holdTheStartOf("createCI_1");
		RunIntake intake = intake();
		intake.start(core.seal(aSequence()));
		RunningCall<Object> run = letTheRunsGoOn();
		open.awaitTheThread();

		RunningCall<Object> stopping = stopOpenRuns(intake);
		assertStaysOpenAt29Seconds(stopping);
		clock.moveTo(NOW.plusSeconds(30));
		stopping.result();

		RunEndReport end = singleEndOf(RUN);
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(errorsOfTheFullRun(end), "null null process-ended");
		open.letItGoOn();
		run.result();
		assertEquals(end, singleEndOf(RUN));
		assertFalse(reports.steps().contains("node-started notify_1"), "a node started after the stop");
	}

	/** The end of the process is the second reason. So it ends the run after 30 seconds, but it is no error of the run. */
	@Test
	void stopOpenRunsReportsTheStoppedRunWhenAnOpenCeliumUserStoppedItAndItsNodeIsStillOpenAfter30Seconds()
			throws Exception {
		StopPoint open = holdTheStartOf("createCI_1");
		RunIntake intake = intake();
		intake.start(core.seal(aSequence()));
		RunningCall<Object> run = letTheRunsGoOn();
		open.awaitTheThread();
		intake.stop(RUN);

		RunningCall<Object> stopping = stopOpenRuns(intake);
		assertStaysOpenAt29Seconds(stopping);
		clock.moveTo(NOW.plusSeconds(30));
		stopping.result();

		RunEndReport end = singleEndOf(RUN);
		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of(), errorsOfTheFullRun(end));
		open.letItGoOn();
		run.result();
		assertEquals(end, singleEndOf(RUN));
	}

	/** The process lives on, so nothing needs the end of the run at a fixed time. The node is open for 10 minutes. */
	@Test
	void stopOpenRunsReturnsAtOnceAndTheRunFailsWithItsLastRequestWhenTheDatabaseIsLost() throws Exception {
		StopPoint open = holdTheStartOf("createCI_1");
		RunIntake intake = intake();
		intake.start(core.seal(aSequence()));
		RunningCall<Object> run = letTheRunsGoOn();
		open.awaitTheThread();

		RunningCall.start(Executors.callable(() -> intake.stopOpenRuns(_ -> true, DATABASE_LOST))).result();
		clock.moveTo(NOW.plusSeconds(600));
		assertTrue(run.staysOpenFor(LOOK_AT_AN_OPEN_CALL), "the run ended while its node was open");
		assertEquals(List.of(), reports.ended(), "the reports of an end while the node is open");
		open.letItGoOn();
		run.result();

		RunEndReport end = singleEndOf(RUN);
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null database-lost");
		assertFalse(reports.steps().contains("node-started notify_1"), "a node started after the stop");
	}

	/** The engine accepted the job message, and the thread of the run did no work yet. */
	@Test
	void stopOpenRunsSendsNothingAndReportsTheFailedRunWhenTheRunWaitsForItsStart() throws Exception {
		RunIntake intake = intake();
		intake.start(core.seal(aSequence()));

		RunningCall<Object> stopping = stopOpenRuns(intake);
		threads.runToTheEnd();
		stopping.result();

		assertEquals(List.of(), reports.steps(), "the reports of a start or of a node");
		RunEndReport end = singleEndOf(RUN);
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null process-ended");
	}

	@Test
	void stopOpenRunsReturnsAtOnceWhenNoRunIsOpen() {
		intake().stopOpenRuns(_ -> true, PROCESS_ENDED);

		assertEquals(List.of(), reports.ended(), "the reports of an end");
	}

	/**
	 * The database of 1 tenant is lost, and the run of another tenant continues. Both runs are open during the call, and
	 * each of them has a second node, which only the other run starts.
	 */
	@Test
	void stopOpenRunsStopsOnlyTheSelectedRunWhenTwoRunsAreOpen() throws Exception {
		StopPoint selected = holdTheStartOf("createCI_1");
		StopPoint other = holdTheStartOf("if_1");
		RunIntake intake = intake();
		intake.start(core.seal(aSequence()));
		intake.start(core.seal(withTheRunId(ANOTHER_RUN,
				WorkflowFixture
					.withOrder(new If("if_1", List.of(), List.of()), new If("if_2", List.of(), List.of()))
					.jobMessage())));
		RunningCall<Object> runs = letTheRunsGoOn();
		selected.awaitTheThread();
		other.awaitTheThread();

		RunningCall.start(Executors.callable(() -> intake.stopOpenRuns(RUN::equals, DATABASE_LOST))).result();
		selected.letItGoOn();
		other.letItGoOn();
		runs.result();

		RunEndReport end = singleEndOf(RUN);
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null database-lost");
		assertEquals(new RunEndReport(ANOTHER_RUN, RunEndState.COMPLETED, List.of(), List.of()),
				singleEndOf(ANOTHER_RUN));
		assertTrue(reports.steps().contains("node-started if_2"), "the other run started its second node");
		assertFalse(reports.steps().contains("node-started notify_1"), "the selected run started its second node");
	}

	/** The report of the start holds the node, so the node is open and sends no request before the test lets it go on. */
	private StopPoint holdTheStartOf(String alias) {
		StopPoint open = new StopPoint();
		reports.atTheStartOfTheNode(alias, open);
		return open;
	}

	private RunningCall<Object> letTheRunsGoOn() {
		return RunningCall.start(() -> {
			threads.runToTheEnd();
			return null;
		});
	}

	/** Stops all runs as at the end of the process, and returns when the call waits for the open nodes or ended. */
	private static RunningCall<Object> stopOpenRuns(RunIntake intake) {
		return RunningCall.start(Executors.callable(() -> intake.stopOpenRuns(_ -> true, PROCESS_ENDED)))
			.untilItWaitsOrEnds();
	}

	/** The call began its wait at {@link #NOW}. 1 second before its end, it still waits, for some real time. */
	private void assertStaysOpenAt29Seconds(RunningCall<Object> stopping) throws InterruptedException {
		clock.moveTo(NOW.plusSeconds(29));
		assertTrue(stopping.staysOpenFor(LOOK_AT_AN_OPEN_CALL), "the call ended while a node was open");
	}

	/** The error of an open node comes from core, which knows the open nodes. So only the other errors count here. */
	private static List<ReportedError> errorsOfTheFullRun(RunEndReport end) {
		return end.errors().stream().filter(error -> error.alias() == null).toList();
	}

	/** 2 nodes in sequence without a reference. */
	private static JobMessage aSequence() {
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("notify_1"))
			.withNode("createCI_1", NODE)
			.withNode("notify_1", NODE)
			.jobMessage();
	}

	private static JobMessage withTheRunId(String run, JobMessage message) {
		return new JobMessage(run, message.tenant(), message.startedBy(), message.startBefore(), message.nodes(),
				message.order(), message.connectors(), message.operations(), message.globalVariables(),
				message.globalProxy(), message.settings(), message.limits(), message.startData());
	}

	private RunEndReport singleEndOf(String run) {
		List<RunEndReport> ends = reports.ended().stream().filter(end -> end.run().equals(run)).toList();
		assertEquals(1, ends.size(), "the number of the reports of the end of the run " + run);
		return ends.getFirst();
	}

	private RunIntake intake() {
		Calculation calculation = CalculationFixture.calculation();
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS, calculation), Optional.empty()),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS, calculation), EVALUATION_THREADS, calculation,
						new ConnectorCounts(System::nanoTime, InstantSource.system())),
				threads);
	}

}
