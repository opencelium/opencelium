package io.opencelium.execution.engine.flow;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.testsupport.assertion.NodeAssertions;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fake.WaitingNode;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode503;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An error in 1 branch of a Parallel stops the full run:
 * <ul>
 * <li>No new node starts: not in the branch of the error, not in another branch, not in a branch around it or in it, and
 * not after the Parallel. This applies to each node type.</li>
 * <li>A node that is open at this moment comes to its end and gets its usual result. The run ends after it.</li>
 * <li>The run is failed. Its errors start with the first one, and they also have each later one, 100 or less
 * together.</li>
 * <li>An internal error does the same, also when it occurs outside a node: in a report on the thread of a branch, or at the
 * start of this thread. The run ends in each case.</li>
 * <li>After the end of the process ended a run with an open node, a late fault of this node is no internal error.</li>
 * <li>The wait of a node before its next try ends immediately, for each reason of the stop. The node is failed with the
 * error of its last try, and the run counts as stopped before its usual end.</li>
 * </ul>
 * A fake executes the nodes and holds them until the test lets them end. After an error, a test waits for the end of the
 * thread of its branch, so the other branch goes on only after the engine knows the error.
 */
class StopProcedureTest {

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

	/** Longer than each limit of a test, so only the stop can end the wait. */
	private static final Duration LONG_WAIT = Duration.ofSeconds(300);

	private final FlowFixture flow = new FlowFixture();

	@Test
	void walkLetsTheOpenNodeEndAndStartsNoLaterNodeWhenANodeOfTheOtherBranchGets404() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1");
		StopPoint failing = holdTheFailing("closeTicket_1");

		flow.start(ORDER);
		flow.awaitOpen(open, failing);
		failing.letItGoOnToItsEnd();
		flow.awaitTheWait();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	@ParameterizedTest(name = "{0} fails first")
	@CsvSource({ "notify_1, closeTicket_1", "closeTicket_1, notify_1" })
	void walkGivesTheFirstErrorAndThenTheSecondOneWhenBothOpenNodesFail(String first, String last) throws Exception {
		StopPoint firstNode = holdTheFailing(first);
		StopPoint lastNode = holdTheFailing(last);

		flow.start(ORDER);
		flow.awaitOpen(firstNode, lastNode);
		firstNode.letItGoOnToItsEnd();
		lastNode.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404(first), statusCode404(last))), flow.end());
		assertEquals(List.of("node-ended " + first + " failed 404", "node-ended " + last + " failed 404"),
				flow.stepsAfterTheOpenPoints());
	}

	/** Each of the 2 nodes has 60 incorrect fields. */
	@Test
	void walkGivesTheFirst100ErrorsWhen2BranchesHaveMoreTogether() throws Exception {
		List<ReportedError> ofTheFirst = incorrectFields("notify_1", 60);
		List<ReportedError> ofTheLast = incorrectFields("closeTicket_1", 60);
		StopPoint first = flow.nodes().hold("notify_1", () -> new NodeOutcome.Failed(null, ofTheFirst));
		StopPoint last = flow.nodes().hold("closeTicket_1", () -> new NodeOutcome.Failed(null, ofTheLast));

		flow.start(ORDER);
		flow.awaitOpen(first, last);
		first.letItGoOnToItsEnd();
		last.letItGoOn();

		List<ReportedError> errors = flow.end().errors();
		assertEquals(100, errors.size(), "the number of the errors");
		assertEquals(ofTheFirst, errors.subList(0, 60));
		assertEquals(ofTheLast.subList(0, 40), errors.subList(60, 100));
	}

	/**
	 * A Parallel is in the first branch of another one. The error is in a branch of the inner one or of the outer one, and
	 * each other branch has an open node with an entry after it.
	 */
	@ParameterizedTest(name = "{0} fails")
	@ValueSource(strings = { "createCI_1", "closeTicket_1" })
	void walkStopsEachBranchWhenAnErrorIsInABranchOf2ParallelsInEachOther(String failingNode) throws Exception {
		List<String> openNodes = Stream.of("createCI_1", "createCI_2", "closeTicket_1")
			.filter(alias -> !alias.equals(failingNode))
			.toList();
		StopPoint failing = holdTheFailing(failingNode);
		StopPoint open = flow.nodes().hold(openNodes.getFirst());
		StopPoint otherOpen = flow.nodes().hold(openNodes.getLast());

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(
						new Parallel("parallel_2",
								List.of(List.of(new Step("createCI_1"), new Step("tagCI_1")),
										List.of(new Step("createCI_2"), new Step("tagCI_2")))),
						new Step("notify_1")), List.of(new Step("closeTicket_1"), new Step("archive_1")))),
				new Step("sendReport_1")));
		flow.awaitOpen(failing, open, otherOpen);
		failing.letItGoOnToItsEnd();
		open.letItGoOnToItsEnd();
		flow.awaitTheWait();
		otherOpen.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404(failingNode))), flow.end());
		assertEquals(List.of("node-ended " + failingNode + " failed 404",
				"node-ended " + openNodes.getFirst() + " done 200", "node-ended " + openNodes.getLast() + " done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	/** The next entry of 1 open branch is an IF, and the one of the other open branch is a Parallel. */
	@Test
	void walkStartsNoIfAndNoParallelWhenAnErrorIsInAnotherBranch() throws Exception {
		StopPoint beforeTheIf = flow.nodes().hold("notify_1");
		StopPoint beforeTheParallel = flow.nodes().hold("archive_1");
		StopPoint failing = holdTheFailing("closeTicket_1");
		flow.conditions().with("if_1", true);

		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(new Step("notify_1"), new If("if_1", List.of(new Step("createCI_1")), List.of())),
						List.of(new Step("archive_1"),
								new Parallel("parallel_2",
										List.of(List.of(new Step("tagCI_1")), List.of(new Step("tagCI_2"))))),
						List.of(new Step("closeTicket_1"))))));
		flow.awaitOpen(beforeTheIf, beforeTheParallel, failing);
		failing.letItGoOnToItsEnd();
		beforeTheIf.letItGoOnToItsEnd();
		beforeTheParallel.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertEquals(List.of(), flow.conditions().calculated(), "the calculated conditions");
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 done 200",
				"node-ended archive_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	/** The condition is open at the error. It still selects its branch, and the node in this branch does not start. */
	@Test
	void walkStartsNoNodeOfTheSelectedBranchWhenTheErrorComesDuringTheCondition() throws Exception {
		StopPoint calculation = flow.conditions().hold("if_1", () -> new ConditionOutcome.Calculated(true));
		StopPoint failing = holdTheFailing("closeTicket_1");

		flow.start(anIfBeside("closeTicket_1"));
		flow.awaitOpen(calculation, failing);
		failing.letItGoOnToItsEnd();
		calculation.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"))), flow.end());
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended if_1 done null then"),
				flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkLetsTheOpenNodeEndAndStartsNoLaterNodeWhenTheConditionOfTheOtherBranchFails() throws Exception {
		ReportedError error = new ReportedError("if_1", "/draft/nodes/if_1/condition", "wrong-result", 0,
				"The condition accepts only true or false, but its value is a text.");
		StopPoint calculation = flow.conditions().hold("if_1", () -> new ConditionOutcome.Failed(error));
		StopPoint open = flow.nodes().hold("closeTicket_1");

		flow.start(anIfBeside("closeTicket_1"));
		flow.awaitOpen(calculation, open);
		calculation.letItGoOnToItsEnd();
		flow.awaitTheWait();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(error)), flow.end());
		assertEquals(List.of("node-ended if_1 failed null", "node-ended closeTicket_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	/** The error comes before the second branch gets its thread, so this branch has no open node. */
	@Test
	void walkStartsNoNodeOfABranchWhenItsThreadGoesOnOnlyAfterTheError() throws Exception {
		StopPoint late = new StopPoint();
		List<Thread> threads = new CopyOnWriteArrayList<>();
		flow.withThreadsOfTheBranches(task -> {
			boolean isLate = !threads.isEmpty();
			Thread thread = Thread.ofVirtual().unstarted(() -> {
				if (isLate) {
					late.run();
				}
				task.run();
			});
			threads.add(thread);
			return thread;
		});
		flow.nodes().with("notify_1", failingWith404("notify_1")).with("closeTicket_1", failingWith404("closeTicket_1"));

		flow.start(ORDER);
		flow.awaitOpen(late);
		assertTrue(threads.getFirst().join(Duration.ofSeconds(10)), "the thread of the first branch ends");
		late.letItGoOn();

		FlowEnd end = flow.end();
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(1, end.errors().size(), "the number of the errors");
		String failed = end.errors().getFirst().alias();
		assertEquals(List.of("node-started parallel_1", "node-ended parallel_1 done null", "node-started " + failed,
				"node-ended " + failed + " failed 404"), flow.steps());
	}

	/** The text of the exception has a value of the run. */
	@Test
	void walkGivesAnInternalErrorAtTheNodeAndLetsTheOpenNodeEndWhenANodeOfABranchThrows() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1");
		StopPoint defect = flow.nodes().hold("closeTicket_1", () -> {
			throw new IllegalStateException("The title is " + NodeAssertions.HIDDEN + ".");
		});

		flow.start(ORDER);
		flow.awaitOpen(open, defect);
		defect.letItGoOnToItsEnd();
		flow.awaitTheWait();
		open.letItGoOn();

		FlowEnd end = flow.end();
		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "closeTicket_1 /draft/nodes/closeTicket_1 internal-error");
		assertAnErrorId(end);
		assertEquals(List.of("node-ended closeTicket_1 failed null", "node-ended notify_1 done 200"),
				flow.stepsAfterTheOpenPoints());
	}

	/** The memory of the JVM is not sufficient for the report of a start, so the fault is outside the action of a node. */
	@Test
	void walkGivesAnInternalErrorAndLetsTheOpenNodeEndWhenTheThreadOfABranchHasAFault() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1");
		StopPoint fault = new StopPoint();
		flow.reports().atTheStartOfTheNode("closeTicket_1", () -> {
			fault.run();
			throw new OutOfMemoryError("No space for " + NodeAssertions.HIDDEN + ".");
		});

		flow.start(ORDER);
		flow.awaitOpen(open, fault);
		fault.letItGoOnToItsEnd();
		flow.awaitTheWait();
		open.letItGoOn();

		assertOnlyAnInternalErrorAndTheEndOfTheOpenNode(flow.end());
	}

	/**
	 * The JVM has no memory for the thread of the second branch, while the node of the first branch is open. The start of
	 * this thread is on the thread of the flow. It does not wait there, so the first wait of the flow comes after the fault.
	 */
	@Test
	void walkGivesAnInternalErrorAndLetsTheOpenNodeEndWhenTheThreadOfABranchDoesNotStart() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1");
		List<Runnable> branches = new CopyOnWriteArrayList<>();
		flow.withThreadsOfTheBranches(task -> {
			branches.add(task);
			return branches.size() == 1 ? Thread.ofPlatform().daemon().unstarted(task) : new Thread(task) {

				@Override
				public void start() {
					open.lookUntilTheThreadIsHere();
					throw new OutOfMemoryError("No thread for " + NodeAssertions.HIDDEN + ".");
				}

			};
		});

		flow.start(ORDER);
		flow.awaitOpen(open);
		flow.awaitTheWait();
		open.letItGoOn();

		assertOnlyAnInternalErrorAndTheEndOfTheOpenNode(flow.end());
	}

	/** Each logger writes each level here. */
	@Test
	void theLogHasTheErrorIdAndTheRunWithoutTheTextOfTheFaultWhenTheThreadOfABranchHasAFault(@TempDir Path backend)
			throws Exception {
		String value = "Value-" + UUID.randomUUID();

		List<String> errorIdAndLines = RecordedLog.linesOf(FaultOfABranchWithAValue.class, value, backend);

		String errorId = errorIdAndLines.getFirst();
		String log = String.join("\n", errorIdAndLines.subList(1, errorIdAndLines.size()));
		assertAll(() -> assertTrue(log.contains(errorId), "the error ID in the log"),
				() -> assertTrue(log.contains(FlowFixture.RUN), "the run ID in the log"),
				() -> assertTrue(log.contains("java.lang.OutOfMemoryError"), "the class of the fault in the log"),
				() -> assertFalse(log.contains(value), "the text of the fault in the log"));
	}

	/**
	 * Executes a Parallel whose second branch has a fault with the value in its text, outside the action of a node. It gives
	 * the error ID, and then each line of the log. It is public, because the test makes it by its name.
	 */
	public static final class FaultOfABranchWithAValue implements Function<String, List<String>> {

		@Override
		public List<String> apply(String value) {
			FlowFixture flow = new FlowFixture();
			flow.reports().atTheStartOfTheNode("closeTicket_1", () -> {
				throw new OutOfMemoryError("No space for " + value + ".");
			});
			try {
				String errorId = assertAnErrorId(flow
					.walk(List.of(new Parallel("parallel_1", List.of(List.of(), List.of(new Step("closeTicket_1")))))));
				return Stream.concat(Stream.of(errorId), RecordedLog.lines().stream()).toList();
			}
			catch (Exception failure) {
				throw new IllegalStateException("The flow gave no end.", failure);
			}
		}

	}

	/** The process closes what an open node needs, so the late fault of the node is no defect. */
	@Test
	void walkGivesTheEndOfTheProcessWithoutAnInternalErrorWhenAnOpenNodeHasAFaultAfterTheEndOfTheRun() throws Exception {
		StopPoint open = flow.nodes().hold("notify_1", StopProcedureTest::aLateFault);

		flow.start(List.of(new Step("notify_1"), new Step("archive_1")));
		flow.awaitOpen(open);
		FlowEnd reported = endWithTheOpenNodes(flow);
		open.letItGoOn();

		assertErrors(reported.errors(), "null null process-ended");
		assertEquals(reported, flow.end());
		assertEquals(List.of("node-ended notify_1 stopped null"), flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesTheEndOfTheProcessWithoutAnInternalErrorWhenAnOpenConditionHasAFaultAfterTheEndOfTheRun()
			throws Exception {
		StopPoint open = flow.conditions().hold("if_1", StopProcedureTest::aLateFault);

		flow.start(List.of(new If("if_1", List.of(new Step("createCI_1")), List.of()), new Step("archive_1")));
		flow.awaitOpen(open);
		FlowEnd reported = endWithTheOpenNodes(flow);
		open.letItGoOn();

		assertErrors(reported.errors(), "null null process-ended");
		assertEquals(reported, flow.end());
		assertEquals(List.of("node-ended if_1 stopped null"), flow.stepsAfterTheOpenPoints());
	}

	/** An operator who stops core must not see an error for each request that was open. Each logger writes each level here. */
	@Test
	void theLogHasNoLineWhenANodeAndAConditionHaveAFaultAfterTheEndOfTheirRun(@TempDir Path backend) throws Exception {
		assertEquals(List.of(), RecordedLog.linesOf(FaultsAfterTheEndOfTheRun.class, NodeAssertions.HIDDEN, backend));
	}

	/**
	 * Executes a run with an open node and a run with an open condition. Both have a fault after the end of their run. It
	 * gives each line of the log. It is public, because the test makes it by its name.
	 */
	public static final class FaultsAfterTheEndOfTheRun implements Function<String, List<String>> {

		@Override
		public List<String> apply(String value) {
			FlowFixture withANode = new FlowFixture();
			FlowFixture withACondition = new FlowFixture();
			try {
				endBeforeTheFaultAt(withANode.nodes().hold("notify_1", StopProcedureTest::aLateFault), withANode,
						new Step("notify_1"));
				endBeforeTheFaultAt(withACondition.conditions().hold("if_1", StopProcedureTest::aLateFault),
						withACondition, new If("if_1", List.of(), List.of()));
				return RecordedLog.lines();
			}
			catch (Exception failure) {
				throw new IllegalStateException("The flow gave no end.", failure);
			}
		}

		private static void endBeforeTheFaultAt(StopPoint open, FlowFixture flow, OrderEntry entry) throws Exception {
			flow.start(List.of(entry));
			flow.awaitOpen(open);
			endWithTheOpenNodes(flow);
			open.letItGoOn();
			flow.end();
		}

	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stops")
	void walkEndsTheWaitWithTheErrorOfTheLastTryAndStartsNoLaterNodeWhenTheRunStopsDuringIt(String reason,
			Consumer<StopSign> stop, RunEndState state, List<String> codes) throws Exception {
		WaitingNode node = waitingNode("createCI_1");
		flow.start(List.of(new Step("createCI_1"), new Step("notify_1")));
		node.awaitTheWait();

		stop.accept(flow.stopSign());

		FlowEnd end = flow.end();
		assertEquals(state, end.state());
		assertEquals(codes, end.errors().stream().map(ReportedError::code).toList());
		assertEquals(statusCode503("createCI_1"), end.errors().getLast());
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 503"), flow.steps());
	}

	static Stream<Arguments> stops() {
		Consumer<StopSign> byTheUser = StopSign::stopByUser;
		Consumer<StopSign> byTheEndOfTheProcess = stop -> stop.stopByProcess(ProcessStopReason.PROCESS_ENDED);
		Consumer<StopSign> byTheLossOfTheDatabase = stop -> stop.stopByProcess(ProcessStopReason.DATABASE_LOST);
		return Stream.of(arguments("an OpenCelium user", byTheUser, RunEndState.STOPPED, List.of("status-code")),
				arguments("the end of the process", byTheEndOfTheProcess, RunEndState.FAILED,
						List.of("process-ended", "status-code")),
				arguments("the loss of the database", byTheLossOfTheDatabase, RunEndState.FAILED,
						List.of("database-lost", "status-code")));
	}

	@Test
	void walkEndsTheWaitWithTheErrorOfTheLastTryWhenANodeOfTheOtherBranchFails() throws Exception {
		WaitingNode node = waitingNode("notify_1");
		StopPoint failing = holdTheFailing("closeTicket_1");
		flow.start(ORDER);
		node.awaitTheWait();
		flow.awaitOpen(failing);

		failing.letItGoOn();

		assertEquals(
				new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1"), statusCode503("notify_1"))),
				flow.end());
		// The failure stops the run before its own report, so each of the 2 reports can be the first one.
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 failed 503"),
				flow.stepsAfterTheOpenPoints().stream().sorted().toList());
	}

	/** After its failure, the node would continue, and no entry comes after it. So the run would be completed. */
	@Test
	void walkGivesStoppedWhenTheUserStopsTheRunDuringTheWaitOfTheLastNodeAndThisNodeContinuesAfterAFailure()
			throws Exception {
		WaitingNode node = waitingNode("createCI_1").withContinue();
		flow.start(List.of(new Step("createCI_1")));
		node.awaitTheWait();

		flow.stopSign().stopByUser();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(), List.of(statusCode503("createCI_1"))), flow.end());
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 503"), flow.steps());
	}

	@Test
	void walkEndsTheWaitInEachOpenRoundAndStopsTheLoopWhenTheUserStopsTheRun() throws Exception {
		List<WaitingNode> nodes = IntStream.range(0, 3).mapToObj(_ -> new WaitingNode("createCI_1", LONG_WAIT)).toList();
		for (int round = 0; round < 3; round++) {
			flow.nodes().withAWait("createCI_1", List.of(round), nodes.get(round));
		}
		flow.loops().with("loop_1", 5, 3);
		flow.start(List.of(new Loop("loop_1", List.of(new Step("createCI_1"))), new Step("sendReport_1")));
		nodes.forEach(WaitingNode::awaitTheWait);

		flow.stopSign().stopByUser();

		FlowEnd end = flow.end();
		assertEquals(RunEndState.STOPPED, end.state());
		assertEquals(List.of("503 [0]", "503 [1]", "503 [2]"),
				end.errors().stream().map(error -> error.statusCode() + " " + error.rounds()).sorted().toList());
		assertEquals("node-ended loop_1 stopped null", flow.steps().getLast());
		assertEquals(3, flow.steps().stream().filter(step -> step.startsWith("node-started createCI_1 ")).count(),
				"the rounds that started");
	}

	/** An interrupt during the open request would let its node fail here. */
	@Test
	void walkEndsTheWaitAndLetsTheNextTryOfTheOtherBranchEndWhenTheUserStopsTheRun() throws Exception {
		StopPoint openTry = new StopPoint();
		flow.nodes()
			.withAWait("closeTicket_1",
					new WaitingNode("closeTicket_1", Duration.ofMillis(1)).inTheNextTry(openTry));
		WaitingNode node = waitingNode("notify_1");
		flow.start(ORDER);
		node.awaitTheWait();
		flow.awaitOpen(openTry);

		flow.stopSign().stopByUser();
		flow.awaitTheStep("node-ended notify_1 failed 503");
		openTry.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode503("notify_1"))), flow.end());
		assertEquals(List.of("node-ended notify_1 failed 503", "node-ended closeTicket_1 done 201"),
				flow.stepsAfterTheOpenPoints());
	}

	private WaitingNode waitingNode(String alias) {
		WaitingNode node = new WaitingNode(alias, LONG_WAIT);
		flow.nodes().withAWait(alias, node);
		return node;
	}

	/** Ends the run as the end of the process does, 30 seconds after its stop. */
	private static FlowEnd endWithTheOpenNodes(FlowFixture flow) {
		flow.stopSign().stopByProcess(ProcessStopReason.PROCESS_ENDED);
		return flow.stopSign().endWithOpenNodes();
	}

	private static <T> T aLateFault() {
		throw new IllegalStateException("The client is closed for " + NodeAssertions.HIDDEN + ".");
	}

	/** The point holds the node open, and the node then fails with the status code 404. */
	private StopPoint holdTheFailing(String alias) {
		return flow.nodes().hold(alias, failingWith404(alias));
	}

	private static Supplier<NodeOutcome> failingWith404(String alias) {
		return () -> new NodeOutcome.Failed(404, List.of(statusCode404(alias)));
	}

	/** An IF with a node in {@code then} and a node after it is in 1 branch, and the node with the alias in the other one. */
	private static List<OrderEntry> anIfBeside(String alias) {
		return List.of(
				new Parallel("parallel_1",
						List.of(List.of(new If("if_1", List.of(new Step("createCI_1")), List.of()), new Step("archive_1")),
								List.of(new Step(alias)))),
				new Step("sendReport_1"));
	}

	private static List<ReportedError> incorrectFields(String alias, int number) {
		return IntStream.range(0, number)
			.mapToObj(i -> new ReportedError(alias, "/draft/nodes/" + alias + "/request/body/field" + i, "missing-value",
					null, "no-place", null, null, "The field has no value."))
			.toList();
	}

	/** A fault outside a node can give its error with or without the alias of the next node, so only its code counts. */
	private void assertOnlyAnInternalErrorAndTheEndOfTheOpenNode(FlowEnd end) {
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("internal-error"), end.errors().stream().map(ReportedError::code).toList());
		assertAnErrorId(end);
		assertFalse(end.toString().contains(NodeAssertions.HIDDEN), "the text of the fault in " + end);
		List<String> steps = flow.stepsAfterTheOpenPoints();
		assertTrue(steps.contains("node-ended notify_1 done 200"), "no end of the open node in " + steps);
		assertEquals(List.of(), steps.stream().filter(step -> step.startsWith("node-started ")).toList(),
				"the nodes that started after the fault");
	}

	/** @return the error ID of the only error of the run, which is not blank */
	private static String assertAnErrorId(FlowEnd end) {
		assertEquals(1, end.errors().size(), "the number of the errors");
		String errorId = end.errors().getFirst().errorId();
		assertFalse(errorId == null || errorId.isBlank(), "no error ID");
		return errorId;
	}

}
