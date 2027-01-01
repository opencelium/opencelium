package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunSettings;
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
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.HeldThreads;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fake.WaitingNode;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.SharedWorkingFile;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode503;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run has a longest run time of 40 seconds. After it, the stop procedure of each other reason applies:
 * <ul>
 * <li>An open node gets its usual result, and no later node starts, also no node that waits for a free place.</li>
 * <li>An open node sends no new request, and no calculation starts.</li>
 * <li>The run is failed with {@code run-too-long}, and the message has the limit. The run also has each error after it.</li>
 * <li>The first reason gives the end state: the end of the time, an earlier error of a node, or an earlier stop by an
 * OpenCelium user. After an earlier reason, the end of the time is no error of the run.</li>
 * <li>When the end of the time prevents nothing, the run has the state of its usual end.</li>
 * <li>A wait before the next try of a node ends with the time, and the node is failed with the error of its last try.</li>
 * </ul>
 * The time starts with the flow, so the wait of the run and the examination of its workflow do not count.
 * <p>
 * The clock moves only when a test moves it, to 1 second before or after the end of the time. In the tests of the flow, a
 * fake executes the nodes, and a node moves the clock while it is open. The 3 tests with a wait of
 * the flow until the end of the time are exceptions. 1 second or 5 milliseconds of their longest run time remain, and the
 * wait uses the real time.
 */
@Timeout(60)
class LongestRunTimeTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant BEFORE_THE_END = Instant.parse("2030-01-02T02:00:39Z");

	private static final Instant AFTER_THE_END = Instant.parse("2030-01-02T02:00:41Z");

	private static final long LONGEST_WAIT_SECONDS = 10;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final MovedClock clock = new MovedClock(START);

	private final FlowFixture flow = new FlowFixture();

	private final StopSign stop = flow.stopSign();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void walkLetsTheOpenNodeEndAndStartsNoLaterNodeWhenTheLongestRunTimeEndsDuringIt() throws Exception {
		limitTheRunTime();
		flow.nodes()
			.with("getTickets_1", endingAt(BEFORE_THE_END, new NodeOutcome.Done(200)))
			.with("createCI_1", endingAt(AFTER_THE_END, new NodeOutcome.Done(201)));

		FlowEnd end = flow.walk(List.of(new Step("getTickets_1"), new Step("createCI_1"), new Step("notify_1")));

		assertRunTooLong(end.state(), end.errors());
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started createCI_1",
				"node-ended createCI_1 done 201"), flow.steps());
	}

	/** 20 of the 21 nodes are open, and the other one waits for a free place. No entry comes after a node. */
	@Test
	void walkStartsNoWaitingNodeWhenTheLongestRunTimeEndsDuringTheWaitForAFreePlace() throws Exception {
		limitTheRunTime();
		List<String> aliases = IntStream.range(0, 21).mapToObj(i -> "notify_" + i).toList();
		List<StopPoint> points = aliases.stream().map(flow.nodes()::hold).toList();
		List<Thread> branches = new CopyOnWriteArrayList<>();
		flow.withThreadsOfTheBranches(work -> {
			Thread thread = Thread.ofPlatform().daemon().unstarted(work);
			branches.add(thread);
			return thread;
		});

		flow.start(List.of(new Parallel("parallel_1",
				aliases.stream().map(alias -> List.<OrderEntry>of(new Step(alias))).toList())));
		until(() -> branches.size() == 21 && branches.stream().allMatch(LongestRunTimeTest::waits),
				"each branch waits in its node or for a free place");
		assertEquals(20, points.stream().filter(StopPoint::isReached).count(), "the open nodes");
		clock.moveTo(AFTER_THE_END);
		points.forEach(StopPoint::letItGoOn);

		FlowEnd end = flow.end();
		assertRunTooLong(end.state(), end.errors());
		assertEquals(20, flow.steps().stream().filter(step -> step.startsWith("node-started notify_")).count(),
				"the nodes that started");
		assertEquals(20, flow.steps().stream().filter(step -> step.endsWith(" done 200")).count(), "the done nodes");
	}

	/** The node has the first page of a list. It is the last entry, so only its next request shows an effect of the stop. */
	@Test
	void walkFailsTheRunWhenTheLongestRunTimeEndsBeforeTheNextRequestOfTheLastNode() throws Exception {
		limitTheRunTime();
		flow.nodes().with("getTickets_1", () -> {
			clock.moveTo(AFTER_THE_END);
			return stop.ofTheRequests().isSet() ? new NodeOutcome.Stopped(206) : new NodeOutcome.Done(200);
		});

		FlowEnd end = flow.walk(List.of(new Step("getTickets_1")));

		assertRunTooLong(end.state(), end.errors());
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 stopped 206"), flow.steps());
	}

	/** The node saw the end of the time before somebody set the clock back, so the run must not be completed. */
	@Test
	void walkFailsTheRunWhenTheClockGoesBackAfterTheLongestRunTimeStoppedTheLastNode() throws Exception {
		limitTheRunTime();
		flow.nodes().with("getTickets_1", () -> {
			clock.moveTo(AFTER_THE_END);
			boolean stopped = stop.ofTheRequests().isSet();
			clock.moveTo(BEFORE_THE_END);
			return stopped ? new NodeOutcome.Stopped(206) : new NodeOutcome.Done(200);
		});

		FlowEnd end = flow.walk(List.of(new Step("getTickets_1")));

		assertRunTooLong(end.state(), end.errors());
	}

	/**
	 * Time also goes on between 2 looks at the clock before the only node of the run. At each of them, the time can be over,
	 * and the run must never be completed without its node.
	 */
	@ParameterizedTest(name = "the time is over after {0} looks at the clock")
	@ValueSource(ints = { 0, 1, 2, 3 })
	void walkNeverGivesCompletedWithoutTheNodeWhenTheLongestRunTimeEndsBetween2LooksAtTheClock(int looksBeforeTheEnd)
			throws Exception {
		AtomicInteger looks = new AtomicInteger();
		LongestRunTime time = new LongestRunTime(() -> {
			int look = looks.getAndIncrement();
			return look == 0 ? START : look <= looksBeforeTheEnd ? BEFORE_THE_END : AFTER_THE_END;
		}, Duration.ofSeconds(40), Duration.ZERO);
		stop.stopAfter(time);

		FlowEnd end = flow.walk(List.of(new Step("notify_1")));

		if (flow.steps().isEmpty()) {
			assertRunTooLong(end.state(), end.errors());
		}
		else {
			assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), end);
		}
	}

	/** The clock needs memory for each time that it gives. The fault of the node must still stop the run. */
	@Test
	void walkGivesAnInternalErrorAndStartsNoLaterNodeWhenTheClockHasNoMemoryDuringTheFaultOfANode() throws Exception {
		AtomicBoolean noMemory = new AtomicBoolean();
		stop.stopAfter(new LongestRunTime(() -> {
			if (noMemory.get()) {
				throw new OutOfMemoryError("No space for a time.");
			}
			return START;
		}, Duration.ofSeconds(40), Duration.ZERO));
		flow.nodes().with("createCI_1", () -> {
			noMemory.set(true);
			throw new OutOfMemoryError("No space for a node.");
		});

		FlowEnd end = flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("internal-error"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(List.of("node-started createCI_1"),
				flow.steps().stream().filter(step -> step.startsWith("node-started")).toList());
	}

	@Test
	void walkGivesCompletedWhenTheLongestRunTimeEndsDuringTheLastRequestOfTheLastNode() throws Exception {
		limitTheRunTime();
		flow.nodes().with("notify_1", endingAt(AFTER_THE_END, new NodeOutcome.Done(204)));

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), flow.walk(List.of(new Step("notify_1"))));
	}

	@Test
	void walkGivesRunTooLongAndThenTheErrorOfTheNodeWhenTheOpenNodeFailsAfterTheLongestRunTime() throws Exception {
		limitTheRunTime();
		flow.nodes()
			.with("createCI_1",
					endingAt(AFTER_THE_END, new NodeOutcome.Failed(404, List.of(statusCode404("createCI_1")))));

		FlowEnd end = flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("run-too-long", "status-code"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(statusCode404("createCI_1"), end.errors().getLast());
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 404"), flow.steps());
	}

	/** The node of the other branch is open from before the error until after the end of the time. */
	@Test
	void walkGivesFailedWithOnlyTheErrorOfTheNodeWhenANodeFailedBeforeTheEndOfTheLongestRunTime() throws Exception {
		limitTheRunTime();
		StopPoint failing = flow.nodes()
			.hold("closeTicket_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("closeTicket_1"))));
		StopPoint open = flow.nodes().hold("notify_1");

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(new Step("notify_1"), new Step("archive_1")), List.of(new Step("closeTicket_1"))))));
		flow.awaitOpen(failing, open);
		clock.moveTo(BEFORE_THE_END);
		failing.letItGoOnToItsEnd();
		clock.moveTo(AFTER_THE_END);
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesStoppedWithoutAnErrorWhenAnOpenCeliumUserStopsTheRunBeforeTheEndOfTheLongestRunTime()
			throws Exception {
		limitTheRunTime();
		flow.nodes().with("createCI_1", () -> {
			clock.moveTo(BEFORE_THE_END);
			stop.stopByUser();
			clock.moveTo(AFTER_THE_END);
			return new NodeOutcome.Done(201);
		});

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of()),
				flow.walk(List.of(new Step("createCI_1"), new Step("notify_1"))));
	}

	/** The node is open from before the end of the time until after the stop. */
	@Test
	void walkGivesRunTooLongWhenAnOpenCeliumUserStopsTheRunAfterTheLongestRunTime() throws Exception {
		limitTheRunTime();
		flow.nodes().with("createCI_1", () -> {
			clock.moveTo(AFTER_THE_END);
			stop.stopByUser();
			return new NodeOutcome.Done(201);
		});

		FlowEnd end = flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertRunTooLong(end.state(), end.errors());
	}

	/**
	 * The engine gets the job message at 02:00:00. The examination of the script ends at 02:01:00, and the flow starts then.
	 * The first IF starts 39 seconds after the flow, and it is calculated. The second one starts 41 seconds after the flow,
	 * and its calculation does not start.
	 */
	@Test
	void startCountsTheTimeFromTheStartOfTheFlowWhenTheExaminationBeforeItIsLongerThanTheLongestRunTime()
			throws Exception {
		SealedJobMessages core = new SealedJobMessages();
		RecordedReports reports = new RecordedReports();
		HeldThreads threads = new HeldThreads();
		RunScriptEngine scriptEngine = FakeRunScriptEngine.thatGives(code -> {
			clock.moveTo(Instant.parse("2030-01-02T02:01:00Z"));
			return FakeRunScriptEngine.prepared(code);
		});
		reports.atTheStartOfTheNode("if_1", () -> clock.moveTo(Instant.parse("2030-01-02T02:01:39Z")));
		reports.atTheStartOfTheNode("if_2", () -> clock.moveTo(Instant.parse("2030-01-02T02:01:41Z")));

		intake(core, reports, scriptEngine, threads).start(core.seal(withALongestRunTimeOf40Seconds(WorkflowFixture
			.withOrder(new If("if_1", List.of(), List.of()), new If("if_2", List.of(), List.of()),
					new Script("script_1"))
			.jobMessage())));
		threads.runToTheEnd();

		assertEquals(List.of("run-started if_1 if_2 script_1", "node-started if_1", "node-ended if_1 done null then",
				"node-started if_2", "node-ended if_2 stopped null"), reports.steps());
		assertEquals(1, reports.ended().size(), "the number of the reports of the end");
		RunEndReport end = reports.ended().getFirst();
		assertRunTooLong(end.state(), end.errors());
	}

	@Test
	void walkGivesRunTooLongWhenTheTimesBeforeAndAfterTheRestartTogetherAreLongerThanTheLongestRunTime()
			throws Exception {
		stop.stopAfter(new LongestRunTime(clock, Duration.ofSeconds(40), Duration.ofSeconds(30)));
		flow.nodes()
			.with("getTickets_1", endingAt(Instant.parse("2030-01-02T02:00:09Z"), new NodeOutcome.Done(200)))
			.with("createCI_1", endingAt(Instant.parse("2030-01-02T02:00:11Z"), new NodeOutcome.Done(201)));

		FlowEnd end = flow.walk(List.of(new Step("getTickets_1"), new Step("createCI_1"), new Step("notify_1")));

		assertRunTooLong(end.state(), end.errors());
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started createCI_1",
				"node-ended createCI_1 done 201"), flow.steps());
	}

	@Test
	void usedGivesTheTimesOfBothProcessesWithoutTheDowntimeWhenTheRunContinuesAfterARestart() {
		LongestRunTime first = new LongestRunTime(clock, Duration.ofSeconds(40), Duration.ZERO);
		clock.moveTo(Instant.parse("2030-01-02T02:00:30Z"));
		Duration usedBefore = first.used();
		clock.moveTo(Instant.parse("2030-01-02T05:00:00Z"));

		LongestRunTime second = new LongestRunTime(clock, Duration.ofSeconds(40), usedBefore);

		assertEquals(Duration.ofSeconds(30), second.used(), "directly after the restart");
		clock.moveTo(Instant.parse("2030-01-02T05:00:04Z"));
		assertEquals(Duration.ofSeconds(34), second.used(), "4 seconds later");
	}

	/** In real time, as the next test. */
	@Test
	void walkGivesRunTooLongAndTheErrorOfTheLastTryWhenTheLastSecondAfterARestartEndsDuringAWait() throws Exception {
		stop.stopAfter(new LongestRunTime(InstantSource.system(), Duration.ofSeconds(300), Duration.ofSeconds(299)));
		flow.nodes().withAWait("createCI_1", new WaitingNode("createCI_1", Duration.ofSeconds(300)));

		assertRunTooLongAndTheErrorOfTheLastTry(flow.walk(List.of(new Step("createCI_1"), new Step("notify_1"))));
	}

	/** In real time, because nothing wakes the flow when a clock of a test moves. The wait of the node is 300 seconds. */
	@Test
	void walkGivesRunTooLongAndTheErrorOfTheLastTryWhenTheLongestRunTimeOf1SecondEndsDuringAWait() throws Exception {
		stop.stopAfter(new LongestRunTime(InstantSource.system(), Duration.ofSeconds(1), Duration.ZERO));
		flow.nodes().withAWait("createCI_1", new WaitingNode("createCI_1", Duration.ofSeconds(300)));

		assertRunTooLongAndTheErrorOfTheLastTry(flow.walk(List.of(new Step("createCI_1"), new Step("notify_1"))));
	}

	@Test
	void walkStartsNoWaitWhenTheLongestRunTimeEndsDuringTheRequestBeforeIt() throws Exception {
		limitTheRunTime();
		flow.nodes()
			.withAWait("createCI_1", new WaitingNode("createCI_1", Duration.ofSeconds(300))
				.afterTheFirstTry(() -> clock.moveTo(AFTER_THE_END)));

		assertRunTooLongAndTheErrorOfTheLastTry(flow.walk(List.of(new Step("createCI_1"), new Step("notify_1"))));
	}

	/**
	 * The first 5 milliseconds of the wait end while the clock still shows the start. The number of looks must be higher
	 * than the looks before this moment. Else the test also passes when the flow does not look at the clock again.
	 */
	@Test
	void walkStartsNoNextTryWhenTheTimerOfTheWaitIsAheadOfTheClockAtTheEndOfTheLongestRunTime() throws Exception {
		AtomicInteger looks = new AtomicInteger();
		InstantSource behind = () -> looks.incrementAndGet() <= 30 ? START : AFTER_THE_END;
		stop.stopAfter(new LongestRunTime(behind, Duration.ofMillis(5), Duration.ZERO));
		flow.nodes().withAWait("createCI_1", new WaitingNode("createCI_1", Duration.ofSeconds(300)));

		assertRunTooLongAndTheErrorOfTheLastTry(flow.walk(List.of(new Step("createCI_1"), new Step("notify_1"))));
	}

	private void assertRunTooLongAndTheErrorOfTheLastTry(FlowEnd end) {
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("run-too-long", "status-code"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(statusCode503("createCI_1"), end.errors().getLast());
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 503"), flow.steps());
	}

	/** The flow starts at the current time of the clock. */
	private void limitTheRunTime() {
		stop.stopAfter(new LongestRunTime(clock, Duration.ofSeconds(40), Duration.ZERO));
	}

	/** The node is open until the time, and then it has the outcome. */
	private Supplier<NodeOutcome> endingAt(Instant time, NodeOutcome outcome) {
		return () -> {
			clock.moveTo(time);
			return outcome;
		};
	}

	/** The only error is one of the full run, and its message has the limit of 40 seconds. */
	private static void assertRunTooLong(RunEndState state, List<ReportedError> errors) {
		assertEquals(RunEndState.FAILED, state);
		assertErrors(errors, "null null run-too-long");
		String message = errors.getFirst().message();
		assertTrue(message.contains("40"), () -> "the limit in the message: " + message);
	}

	private static boolean waits(Thread thread) {
		return thread.getState() == Thread.State.WAITING || thread.getState() == Thread.State.TIMED_WAITING;
	}

	private static void until(BooleanSupplier condition, String description) {
		long start = System.nanoTime();
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), description);
			Thread.onSpinWait();
		}
	}

	private static JobMessage withALongestRunTimeOf40Seconds(JobMessage message) {
		return new JobMessage(message.run(), message.tenant(), message.startedBy(), message.startBefore(),
				message.nodes(), message.order(), message.connectors(), message.operations(), message.globalVariables(),
				message.globalProxy(), new RunSettings("Europe/Berlin", 40, false), message.limits(),
				message.startData());
	}

	private RunIntake intake(SealedJobMessages core, RecordedReports reports, RunScriptEngine scriptEngine,
			HeldThreads threads) {
		Calculation calculation = CalculationFixture.calculation();
		return new RunIntake(new JobMessageOpen(core.keys()), SharedWorkingFile.get(), reports, clock,
				new RunPreparation(NodeFixture.actionWith(EVALUATION_THREADS, calculation), Optional.of(scriptEngine)),
				new RunExecution(NodeFixture.actionWith(EVALUATION_THREADS, calculation), EVALUATION_THREADS, calculation,
						new ConnectorCounts(System::nanoTime, InstantSource.system()), new UsedRunTimes()),
				threads);
	}

}
