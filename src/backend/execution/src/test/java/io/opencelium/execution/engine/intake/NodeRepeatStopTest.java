package io.opencelium.execution.engine.intake;

import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeLoops;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The first request of a run gets the status code 500, and each later one 503. The run has the nodes `createCI_1` with a
/// repeat after 300 seconds and `notify_1` in sequence. No test waits for the end of this time.
@Timeout(60)
class NodeRepeatStopTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final long LONGEST_WAIT_SECONDS = 10;

	private static final List<OrderEntry> ORDER = List.of(new Step("createCI_1"), new Step("notify_1"));

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	private final MovedClock clock = new MovedClock(NOW);

	private final AtomicReference<Runnable> workOfTheRun = new AtomicReference<>();

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void answerEachRequest() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).inScenario("the requests")
			.whenScenarioStateIs(Scenario.STARTED)
			.willSetStateTo("later")
			.willReturn(aResponse().withStatus(500)));
		externalSystem.stubFor(any(anyUrl()).inScenario("the requests")
			.whenScenarioStateIs("later")
			.willReturn(aResponse().withStatus(503)));
	}

	@Test
	void stopEndsTheRunWithTheErrorOfTheNodeAndNoRequestFollowsWhenTheNodeWaits() throws Exception {
		RunIntake intake = intake();
		RunningCall<Object> run = startUntilTheWait(intake);

		intake.stop(RUN);
		run.result();

		RunEndReport end = singleEnd();
		assertEquals(RunEndState.STOPPED, end.state());
		assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 status-code");
		assertEquals(500, end.errors().getFirst().statusCode());
		assertEquals(List.of("run-started createCI_1 notify_1", "node-started createCI_1",
				"node-ended createCI_1 failed 500"), reports.steps());
		assertEquals(1, numberOfRequests(), "the requests");
	}

	/// The clock stands still, so a call that gives the wait its 30 seconds does not end.
	@Test
	void stopOpenRunsReturnsWithoutItsLongestWaitAndReportsNoEndWhenTheNodeWaits() throws Exception {
		RunIntake intake = intake();
		RunningCall<Object> run = startUntilTheWait(intake);

		RunningCall<Object> stopping = RunningCall
			.start(Executors.callable(() -> intake.stopOpenRuns(_ -> true, ProcessStopReason.PROCESS_ENDED)));
		try {
			assertTrue(stopping.endsInTime(), "the call ends while the clock stands still");
		}
		finally {
			clock.moveTo(NOW.plusSeconds(30));
		}
		run.result();

		assertEquals(List.of(), reports.ended(), "the reports of an end");
		// The next process executes the node again, so a result of it here would be wrong.
		assertEquals(List.of("run-started createCI_1 notify_1", "node-started createCI_1"),
				reports.steps().stream().filter(step -> !step.equals("node-ended createCI_1 stopped null")).toList());
		assertEquals(1, numberOfRequests(), "the requests");
	}

	/// The test leaves out the first wait, and the second one is the wait of the flow.
	@Test
	void walkGivesTheErrorOfTheSecondTryWithTheNumberOfTriesWhenTheStopComesDuringTheSecondWait() throws Exception {
		StopSign stop = new StopSign();
		AtomicInteger waits = new AtomicInteger();
		CountDownLatch secondWait = new CountDownLatch(1);
		NodeAction action = NodeFixture.actionWith(EVALUATION_THREADS);
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS,
				RunStartFixture.aStart(Map.of("createCI_1", List.of())).withOrder(ORDER).build())) {
			NodeExecution nodes = new RequestNodes(action, Map.of("createCI_1", aNodeWithARepeat(action)), Optional.empty(),
					data, stop.ofTheRequests());
			NodeExecution withoutTheFirstWait = (alias, rounds, wait, turn) -> nodes.execute(alias, rounds, length -> {
				if (waits.incrementAndGet() == 1) {
					return true;
				}
				secondWait.countDown();
				return wait.beforeTheNextTry(length);
			}, turn);
			RunningCall<FlowEnd> run = RunningCall.start(() -> new Flow(RUN, withoutTheFirstWait, new FakeConditions(),
					new FakeLoops(), reports, Thread.ofVirtual().factory(), stop, FlowFixture.NO_CONNECTORS)
				.walk(ORDER));
			assertTrue(secondWait.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "the node comes to its second wait");
			run.untilItWaits();

			stop.stopByUser();

			FlowEnd end = run.result();
			assertEquals(RunEndState.STOPPED, end.state());
			assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 status-code");
			ReportedError error = end.errors().getFirst();
			assertEquals(503, error.statusCode());
			assertTrue(Pattern.compile("\\b2\\b").matcher(error.message()).find(),
					"the number of tries in " + error.message());
			assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 503"), reports.steps());
			assertEquals(2, numberOfRequests(), "the requests");
		}
	}

	private static ReadyNode aNodeWithARepeat(NodeAction action) {
		return new ReadyNode(
				NodeFixture.preparedOperation(action,
						NodeFixture.withRetry(NodeFixture.node("createCI_1", NodeFixture.getOf(url())), 5, 300)),
				null, FakeNodeSecrets.none(), OnError.STOP);
	}

	/// Gives the call that executes the run. It waits before its second try.
	private RunningCall<Object> startUntilTheWait(RunIntake intake) {
		intake.start(core.seal(WorkflowFixture.withOrder(new Step("createCI_1"), new Step("notify_1"))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "%s", "retry": { "maxAttempts": 3, "delaySeconds": 300 } }"""
				.formatted(url()))
			.withNode("notify_1", NodeFixture.getOf(url()))
			.jobMessage()));
		RunningCall<Object> run = RunningCall.start(Executors.callable(workOfTheRun.get()));
		until(() -> numberOfRequests() == 1, "the first request");
		return run.untilItWaits();
	}

	/// The test executes the run on a thread of its own, so that it sees the wait of this thread.
	private RunIntake intake() {
		NodeAction action = NodeFixture.actionWith(EVALUATION_THREADS);
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(action, Optional.empty()),
				new RunExecution(action, EVALUATION_THREADS,
						CalculationFixture.calculation(),
						new ConnectorCounts(System::nanoTime, InstantSource.system())),
				work -> {
					workOfTheRun.set(work);
					return Thread.ofVirtual().unstarted(() -> {
					});
				});
	}

	private RunEndReport singleEnd() {
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		return reports.ended().getFirst();
	}

	private static int numberOfRequests() {
		return externalSystem.findAll(anyRequestedFor(anyUrl())).size();
	}

	private static String url() {
		return "http://127.0.0.1:" + externalSystem.port() + "/objects";
	}

	private static void until(BooleanSupplier condition, String description) {
		long start = System.nanoTime();
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), description);
			Thread.onSpinWait();
		}
	}

}
