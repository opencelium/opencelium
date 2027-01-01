package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.authentication.RequestTurn.Taken;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.engine.limits.CountedRequest;
import io.opencelium.execution.request.RetryAfter;
import io.opencelium.execution.request.TooManyRequests;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode503;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.until;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The clock of the counts stands still, so no wait at a pace ends itself. Each node asks for its turns as the action of a
/// node does. Its first turn is the one that it got before its start.
@Timeout(60)
class FlowTurnTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final String TICKETS = "6f1c2a";

	private static final String CMDB = "8b20d4";

	private static final Duration AN_HOUR = Duration.ofHours(1);

	private static final FlowEnd COMPLETED = new FlowEnd(RunEndState.COMPLETED, List.of());

	private static final FlowEnd STOPPED = new FlowEnd(RunEndState.STOPPED, List.of());

	private final FlowFixture flow = new FlowFixture();

	private final AtomicLong now = new AtomicLong();

	/// By alias. A `request` node and a script are not in it.
	private final Map<String, String> connectors = new HashMap<>();

	private ConnectorCounts counts;

	@Test
	void walkStartsTheThirdNodeOnlyAfterTheEndOfARequestWhenTheConnectorPermits2OpenRequests() throws Exception {
		useTheLimits(new ConnectorLimits(2, null));
		List<StopPoint> requests = List.of(new StopPoint(), new StopPoint(), new StopPoint());
		for (int number = 0; number < 3; number++) {
			StopPoint request = requests.get(number);
			addANode("notify_" + number, TICKETS, turn -> send(turn, request));
		}

		flow.start(List.of(parallelOf(aliases(3))));
		until(() -> open(requests) >= 2, "2 requests are open");
		flow.awaitEachWait();

		assertEquals(2, open(requests), "the open requests");
		assertEquals(2, started().size(), "the nodes that started");
		requests.stream().filter(StopPoint::isReached).findFirst().orElseThrow().letItGoOn();
		until(() -> open(requests) == 3, "the third request is open");
		requests.forEach(StopPoint::letItGoOn);
		assertEquals(COMPLETED, flow.end());
		assertEquals(3, flow.steps().stream().filter(step -> step.endsWith(" done 200")).count(), "the done nodes");
	}

	@Test
	void walkEndsWithoutAStartOfTheNodeWhenTheUserStopsTheRunInTheWaitBeforeItsFirstRequest() throws Exception {
		useTheLimits(pace(1, 3_600));
		addANode("getTickets_1", TICKETS, FlowTurnTest::send);
		addANode("createCI_1", TICKETS, FlowTurnTest::send);
		flow.start(List.of(new Step("getTickets_1"), new Step("createCI_1")));
		flow.awaitTheStep("node-ended getTickets_1 done 200");
		flow.awaitEachWait();

		flow.stopSign().stopByUser();

		assertEquals(STOPPED, flow.end());
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200"), flow.steps());
		assertALaterRunGetsItsTurn();
	}

	@Test
	void walkGivesTheStoppedNodeWithItsLastStatusCodeWhenTheUserStopsTheRunInTheWaitBetween2Requests()
			throws Exception {
		useTheLimits(pace(1, 3_600));
		addANode("getItems_1", TICKETS, FlowTurnTest::sendTwo);
		flow.start(List.of(new Step("getItems_1")));
		flow.awaitTheStep("node-started getItems_1");
		flow.awaitEachWait();

		flow.stopSign().stopByUser();

		assertEquals(STOPPED, flow.end());
		assertEquals(List.of("node-started getItems_1", "node-ended getItems_1 stopped 206"), flow.steps());
		assertALaterRunGetsItsTurn();
	}

	/// The wait before the next try ends itself, and then the next try waits for its connector.
	@Test
	void walkGivesTheErrorOfTheFailedTryWhenTheUserStopsTheRunInTheWaitForTheTurnOfTheNextTry() throws Exception {
		useTheLimits(pace(1, 3_600));
		connectors.put("createCI_1", TICKETS);
		StopPoint secondTry = new StopPoint();
		flow.nodes().withTurns("createCI_1", (wait, turn) -> {
			send(turn);
			assertTrue(wait.beforeTheNextTry(Duration.ofMillis(1)), "the run goes on after the wait");
			secondTry.run();
			assertEquals(Taken.RUN_ENDS, turn.take());
			flow.stopSign().ofTheRequests().preventsTheNextTry();
			return new NodeOutcome.Failed(503, List.of(statusCode503("createCI_1")));
		});
		flow.start(List.of(new Step("createCI_1")));
		flow.awaitOpen(secondTry);
		secondTry.letItGoOn();
		flow.awaitEachWait();

		flow.stopSign().stopByUser();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode503("createCI_1"))), flow.end());
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 503"), flow.steps());
		assertALaterRunGetsItsTurn();
	}

	/// Nobody wakes the wait at the end of the time.
	@Test
	void walkGivesRunTooLongAndDoesNotStartTheNodeWhenTheLongestRunTimeEndsInItsWait() throws Exception {
		useTheLimits(pace(1, 3_600));
		addANode("getTickets_1", TICKETS, FlowTurnTest::send);
		addANode("createCI_1", TICKETS, FlowTurnTest::send);
		flow.stopSign().stopAfter(new LongestRunTime(InstantSource.system(), Duration.ofMillis(300), Duration.ZERO));

		FlowEnd end = flow.walk(List.of(new Step("getTickets_1"), new Step("createCI_1")));

		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("run-too-long"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(List.of(), flow.steps().stream().filter(step -> step.contains("createCI_1")).toList());
		assertALaterRunGetsItsTurn();
	}

	/// The 20 open nodes have another connector and all places of the run.
	@Test
	void walkGivesTheTurnBackAndDoesNotStartTheNodeWhenTheUserStopsTheRunInTheWaitForAPlace() throws Exception {
		useTheLimits(new ConnectorLimits(20, null));
		StopPoint request = new StopPoint();
		aliases(20).forEach(alias -> addANode(alias, CMDB, turn -> send(turn, request)));
		addANode("createCI_1", TICKETS, FlowTurnTest::send);
		List<List<OrderEntry>> branches = new ArrayList<>(parallelOf(aliases(20)).branches());
		branches.add(List.of(new If("if_1", List.of(new Step("createCI_1")), List.of())));
		StopPoint condition = flow.conditions().hold("if_1", () -> new ConditionOutcome.Calculated(true));
		flow.start(List.of(new Parallel("parallel_1", branches)));
		until(() -> started().size() == 20, "20 nodes are open");
		flow.awaitOpen(condition);
		condition.letItGoOn();
		flow.awaitTheStep("node-ended if_1 done null then");
		flow.awaitEachWait();
		CountedRequest ofALaterRun = counts.of(ACME, TICKETS).nextRequest(new ConnectorLimits(1, null));
		assertEquals(Optional.empty(), ofALaterRun.takeTheTurn(), "the node has its turn");

		flow.stopSign().stopByUser();
		request.letItGoOn();

		assertEquals(STOPPED, flow.end());
		assertEquals(List.of(), flow.steps().stream().filter(step -> step.contains("createCI_1")).toList());
		assertEquals(Optional.of(Duration.ZERO), ofALaterRun.takeTheTurn(), "the turn after the stop");
	}

	/// The IF needs no place, so it can hold its nodes until all others wait.
	@Test
	void walkExecutesTheNodesOfAnotherConnectorAndWithoutOneWhen21NodesWaitBeforeTheirFirstRequest() throws Exception {
		useTheLimits(pace(1, 3_600));
		sendARequestOfAnotherRun();
		aliases(21).forEach(alias -> addANode(alias, TICKETS, FlowTurnTest::send));

		assertTheOtherNodesEndDuringTheWaitsOf(21);

		assertEquals(List.of(), started(), "the nodes that started");
		flow.stopSign().stopByUser();
		assertEquals(STOPPED, flow.end());
		assertALaterRunGetsItsTurn();
	}

	/// 20 open nodes are the limit of a run. No node asks for its second turn before each one sent its first request: else an
	/// early node takes 2 of the 20 places of the pace, and a late one does not start.
	@Test
	void walkExecutesTheNodesOfAnotherConnectorAndWithoutOneWhen20NodesWaitBetween2Requests() throws Exception {
		useTheLimits(pace(20, 3_600));
		CountDownLatch firstRequests = new CountDownLatch(20);
		aliases(20).forEach(alias -> addANode(alias, TICKETS, turn -> sendTwo(turn, () -> {
			firstRequests.countDown();
			await(firstRequests);
		})));

		assertTheOtherNodesEndDuringTheWaitsOf(20);

		assertEquals(20, started().size(), "the nodes that started");
		flow.stopSign().stopByUser();
		assertEquals(STOPPED, flow.end());
		assertEquals(20, flow.steps().stream().filter(step -> step.endsWith(" stopped 206")).count(),
				"the stopped nodes");
	}

	/// A turn that nobody gives back stops the connector until the end of the process. A request that went out counts in the
	/// pace, also when a defect ends its node.
	@ParameterizedTest(name = "{0}")
	@MethodSource("endsOfANode")
	void walkGivesTheTurnBackWhenTheNodeEndsWith(String description, Duration untilTheNextRequest,
			Function<RequestTurn, NodeOutcome> node) throws Exception {
		ConnectorLimits limits = new ConnectorLimits(1, new Pace(1, 10));
		useTheLimits(limits);
		addANode("createCI_1", TICKETS, node);

		flow.walk(List.of(new Step("createCI_1")));

		assertTrue(flow.steps().contains("node-started createCI_1"), () -> "the steps " + flow.steps());
		assertEquals(Optional.of(untilTheNextRequest), counts.of(ACME, TICKETS).nextRequest(limits).takeTheTurn(),
				"the turn of the next request");
	}

	static Stream<Arguments> endsOfANode() {
		Duration atOnce = Duration.ZERO;
		Duration afterThePeriod = Duration.ofSeconds(10);
		return Stream.of(
				arguments("an incorrect value", atOnce,
						ending(_ -> new NodeOutcome.Failed(null, List.of(statusCode503("createCI_1"))))),
				arguments("a stop before its request", atOnce, ending(_ -> new NodeOutcome.Stopped(null))),
				arguments("an exception before its request", atOnce, ending(turn -> {
					turn.take();
					throw new IllegalStateException("A defect of the engine.");
				})),
				arguments("an exception during its request", afterThePeriod, ending(turn -> {
					turn.take();
					turn.take();
					throw new IllegalStateException("A defect of the engine.");
				})),
				arguments("a fault of the JVM during its request", afterThePeriod, ending(turn -> {
					turn.take();
					turn.take();
					throw new OutOfMemoryError("No space.");
				})), arguments("a failed request", afterThePeriod, ending(turn -> {
					send(turn);
					return new NodeOutcome.Failed(503, List.of(statusCode503("createCI_1")));
				})), arguments("a done request", afterThePeriod, ending(FlowTurnTest::send)));
	}

	private static Function<RequestTurn, NodeOutcome> ending(Function<RequestTurn, NodeOutcome> node) {
		return node;
	}

	/// The node calculates its values for 7 seconds. From the start of its turn, only 3 seconds would remain.
	@Test
	void walkMeasuresThePeriodFromTheRequestWhenTheNodeHasItsTurnMuchEarlier() throws Exception {
		useTheLimits(pace(1, 10));
		addANode("createCI_1", TICKETS, turn -> {
			now.addAndGet(Duration.ofSeconds(7).toNanos());
			return send(turn);
		});

		flow.walk(List.of(new Step("createCI_1")));

		assertEquals(Optional.of(Duration.ofSeconds(10)), counts.of(ACME, TICKETS).nextRequest(pace(1, 10)).takeTheTurn());
	}

	/// `createCI_1` sends 2 requests, and `notify_1` starts to wait during the first one, so its request is between them.
	/// The wait of `notify_1` comes before its start, and thus before its values.
	@Test
	void walkGivesTheNodeAfterAWaitOnlyForTheTurnThatWasNotFreeWhen2NodesShareTheConnector() throws Exception {
		useTheLimits(new ConnectorLimits(1, null));
		List<Taken> ofTheFirstNode = new CopyOnWriteArrayList<>();
		List<Taken> ofTheSecondNode = new CopyOnWriteArrayList<>();
		StopPoint firstRequest = new StopPoint();
		StopPoint between = new StopPoint();
		addANode("createCI_1", TICKETS, turn -> {
			ofTheFirstNode.add(turn.take());
			turn.take();
			firstRequest.run();
			turn.requestEnded(null);
			ofTheFirstNode.add(turn.take());
			turn.take();
			turn.requestEnded(null);
			return new NodeOutcome.Done(200);
		});
		addANode("notify_1", TICKETS, turn -> {
			ofTheSecondNode.add(turn.take());
			turn.take();
			between.run();
			turn.requestEnded(null);
			return new NodeOutcome.Done(200);
		});
		StopPoint condition = flow.conditions().hold("if_1", () -> new ConditionOutcome.Calculated(true));
		flow.start(List.of(new Parallel("parallel_1", List.of(List.of(new Step("createCI_1")),
				List.of(new If("if_1", List.of(new Step("notify_1")), List.of()))))));
		flow.awaitOpen(firstRequest, condition);
		condition.letItGoOn();
		flow.awaitTheStep("node-ended if_1 done null then");
		flow.awaitEachWait();

		firstRequest.letItGoOn();
		flow.awaitOpen(between);
		flow.awaitEachWait();
		between.letItGoOn();

		assertEquals(COMPLETED, flow.end());
		assertEquals(List.of(Taken.AT_ONCE, Taken.AFTER_A_WAIT), ofTheFirstNode, "the turns of createCI_1");
		assertEquals(List.of(Taken.AT_ONCE), ofTheSecondNode, "the turns of notify_1");
	}

	/// The external system refuses the request of another run while the node calculates its values. Nobody wakes the wait at
	/// its end, so the node looks at the clock again after this short time.
	@Test
	void walkGivesTheNodeNotNowAndThenAfterAWaitWhenAnotherRequestIsRefusedBetweenItsTurnAndItsRequest()
			throws Exception {
		Duration wait = Duration.ofMillis(300);
		useTheLimits(new ConnectorLimits(2, null));
		CountedRequest refused = anOpenRequestOfAnotherRun();
		List<Taken> taken = new CopyOnWriteArrayList<>();
		StopPoint values = new StopPoint();
		addANode("createCI_1", TICKETS, turn -> {
			taken.add(turn.take());
			values.run();
			taken.add(turn.take());
			taken.add(turn.take());
			taken.add(turn.take());
			turn.requestEnded(null);
			return new NodeOutcome.Done(200);
		});
		flow.start(List.of(new Step("createCI_1")));
		flow.awaitOpen(values);

		refused.ended(refusalFor(wait));
		values.letItGoOn();
		until(() -> taken.size() >= 2, "the node asks for its turn a second time");
		flow.awaitEachWait();

		assertEquals(List.of(Taken.AT_ONCE, Taken.NOT_NOW), List.copyOf(taken), "the turns until the wait");
		assertEquals(List.of("node-started createCI_1"), flow.steps(), "the steps until the wait");
		now.addAndGet(wait.toNanos());
		assertEquals(COMPLETED, flow.end());
		assertEquals(List.of(Taken.AT_ONCE, Taken.NOT_NOW, Taken.AFTER_A_WAIT, Taken.AT_ONCE), taken);
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 done 200"), flow.steps());
	}

	@Test
	void walkGivesTheStoppedNodeAndItsTurnBackWhenTheUserStopsTheRunInTheWaitAfterARefusalBetween2Requests()
			throws Exception {
		useTheLimits(new ConnectorLimits(2, null));
		CountedRequest refused = anOpenRequestOfAnotherRun();
		addANode("getItems_1", TICKETS, turn -> {
			send(turn);
			waitUntilTheStop(turn, () -> refused.ended(refusalFor(AN_HOUR)));
			return new NodeOutcome.Stopped(206);
		});
		flow.start(List.of(new Step("getItems_1")));
		flow.awaitTheStep("node-started getItems_1");
		flow.awaitEachWait();
		assertEquals(List.of("node-started getItems_1"), flow.steps(), "the steps until the stop");

		flow.stopSign().stopByUser();

		assertEquals(STOPPED, flow.end());
		assertEquals(List.of("node-started getItems_1", "node-ended getItems_1 stopped 206"), flow.steps());
		now.addAndGet(AN_HOUR.toNanos());
		assertEquals(Optional.of(Duration.ZERO),
				counts.of(ACME, TICKETS).nextRequest(new ConnectorLimits(1, new Pace(1, 3_600))).takeTheTurn(),
				"the turn of a later run after the wait");
	}

	/// 20 open nodes are the limit of a run, and each of them has its turn at the refusal.
	@Test
	void walkExecutesTheNodesOfAnotherConnectorAndWithoutOneWhen20NodesWithATurnWaitAfterARefusal() throws Exception {
		useTheLimits(new ConnectorLimits(21, null));
		CountedRequest refused = anOpenRequestOfAnotherRun();
		CyclicBarrier eachNodeHasItsTurn = new CyclicBarrier(20, () -> refused.ended(refusalFor(AN_HOUR)));
		aliases(20).forEach(alias -> addANode(alias, TICKETS, turn -> {
			waitUntilTheStop(turn, () -> await(eachNodeHasItsTurn));
			return new NodeOutcome.Stopped(null);
		}));

		assertTheOtherNodesEndDuringTheWaitsOf(20);

		assertEquals(20, started().size(), "the nodes that started");
		flow.stopSign().stopByUser();
		assertEquals(STOPPED, flow.end());
		assertEquals(20, flow.steps().stream().filter(step -> step.endsWith(" stopped null")).count(),
				"the stopped nodes");
	}

	private static void waitUntilTheStop(RequestTurn turn, Runnable untilTheRefusal) {
		assertEquals(Taken.AT_ONCE, turn.take(), "the turn");
		untilTheRefusal.run();
		assertEquals(Taken.NOT_NOW, turn.take(), "the turn directly before the request");
		assertEquals(Taken.RUN_ENDS, turn.take(), "the turn after the wait");
	}

	private CountedRequest anOpenRequestOfAnotherRun() {
		CountedRequest request = counts.of(ACME, TICKETS).nextRequest(null);
		assertEquals(Optional.of(Duration.ZERO), request.takeTheTurn());
		request.wentOut();
		return request;
	}

	private static TooManyRequests refusalFor(Duration wait) {
		return new TooManyRequests(new RetryAfter.Delay(wait));
	}

	private void useTheLimits(ConnectorLimits limits) {
		counts = new ConnectorCounts(now::get, InstantSource.system());
		flow.withTurns(alias -> Optional.ofNullable(connectors.get(alias))
			.map(connector -> counts.of(ACME, connector).nextRequest(limits)));
	}

	private void addANode(String alias, String connector, Function<RequestTurn, NodeOutcome> node) {
		connectors.put(alias, connector);
		flow.nodes().withTurns(alias, (_, turn) -> node.apply(turn));
	}

	/// A request that stays in the sequence after the end of its run stops the connector until the end of the process.
	private void assertALaterRunGetsItsTurn() {
		assertEquals(Optional.of(Duration.ZERO), counts.of(ACME, TICKETS).nextRequest(null).takeTheTurn(),
				"the turn of a later run without limits");
	}

	private void sendARequestOfAnotherRun() {
		anOpenRequestOfAnotherRun().ended(null);
	}

	/// The other nodes are `getCI_1` with another connector and the `request` node `getStatus_1`.
	private void assertTheOtherNodesEndDuringTheWaitsOf(int nodes) throws Exception {
		addANode("getCI_1", CMDB, FlowTurnTest::send);
		List<List<OrderEntry>> branches = new ArrayList<>(parallelOf(aliases(nodes)).branches());
		branches.add(List.of(new If("if_1", List.of(new Step("getCI_1"), new Step("getStatus_1")), List.of())));
		StopPoint condition = flow.conditions().hold("if_1", () -> new ConditionOutcome.Calculated(true));
		flow.start(List.of(new Parallel("parallel_1", branches)));
		flow.awaitOpen(condition);
		flow.awaitEachWait();

		condition.letItGoOn();
		flow.awaitTheStep("node-ended getCI_1 done 200");
		flow.awaitTheStep("node-ended getStatus_1 done 200");

		assertEquals(List.of(), flow.steps().stream().filter(step -> step.startsWith("node-ended notify_")).toList(),
				"the ends of the nodes that wait");
	}

	private static NodeOutcome send(RequestTurn turn) {
		return send(turn, () -> {
		});
	}

	/// The first call gets the turn, and the request counts from the second.
	private static NodeOutcome send(RequestTurn turn, Runnable whileTheRequestIsOpen) {
		if (turn.take() == Taken.RUN_ENDS || turn.take() == Taken.RUN_ENDS) {
			return new NodeOutcome.Stopped(null);
		}
		whileTheRequestIsOpen.run();
		turn.requestEnded(null);
		return new NodeOutcome.Done(200);
	}

	private static NodeOutcome sendTwo(RequestTurn turn) {
		return sendTwo(turn, () -> {
		});
	}

	private static NodeOutcome sendTwo(RequestTurn turn, Runnable between) {
		send(turn);
		between.run();
		return send(turn) instanceof NodeOutcome.Done done ? done : new NodeOutcome.Stopped(206);
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(10, TimeUnit.SECONDS), "each node comes to this point");
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	private static void await(CyclicBarrier barrier) {
		try {
			barrier.await(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
		catch (BrokenBarrierException | TimeoutException notEachNode) {
			throw new AssertionError("Not each node comes to this point.", notEachNode);
		}
	}

	private static ConnectorLimits pace(int requests, int seconds) {
		return new ConnectorLimits(null, new Pace(requests, seconds));
	}

	private static long open(List<StopPoint> requests) {
		return requests.stream().filter(StopPoint::isReached).count();
	}

	private List<String> started() {
		return flow.steps().stream().filter(step -> step.startsWith("node-started notify_")).toList();
	}

	private static List<String> aliases(int number) {
		return IntStream.range(0, number).mapToObj(i -> "notify_" + i).toList();
	}

	private static Parallel parallelOf(List<String> aliases) {
		return new Parallel("parallel_1", aliases.stream().map(alias -> List.<OrderEntry>of(new Step(alias))).toList());
	}

}
