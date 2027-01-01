package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.WaitingNode;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode503;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The waits are real here. A wait of 300 seconds is longer than each limit of a test, so only a stop can end it, and a wait
/// of 1 millisecond ends itself.
@Timeout(60)
class FlowWaitTest {

	private static final Duration LONG = Duration.ofSeconds(300);

	private static final Duration SHORT = Duration.ofMillis(1);

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final long LONGEST_WAIT_SECONDS = 10;

	private static final int PLACES = 20;

	private final FlowFixture flow = new FlowFixture();

	/// 1 for each other node of [#startWithoutAFreePlaceAfterTheWait].
	private final List<StopPoint> otherNodes = IntStream.range(0, PLACES)
		.mapToObj(i -> flow.nodes().hold("notify_" + i))
		.toList();

	@Test
	void walkStartsTheNextTryOnlyAfterTheEndOfAnOpenNodeWhenNoPlaceIsFreeAfterTheWait() throws Exception {
		startWithoutAFreePlaceAfterTheWait(new WaitingNode("createCI_1", SHORT));

		otherNodes.getFirst().letItGoOn();
		flow.awaitTheStep("node-ended createCI_1 done 201");

		assertEquals(List.of("node-ended notify_0 done 200", "node-ended createCI_1 done 201"), endsOfTheNodes());
		otherNodes.forEach(StopPoint::letItGoOn);
		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), flow.end());
	}

	@Test
	void walkGivesTheErrorOfTheLastTryWhenTheUserStopsTheRunWhileTheNextTryWaitsForAFreePlace() throws Exception {
		startWithoutAFreePlaceAfterTheWait(new WaitingNode("createCI_1", SHORT));
		flow.awaitTheRest();

		flow.stopSign().stopByUser();
		flow.awaitTheStep("node-ended createCI_1 failed 503");
		otherNodes.forEach(StopPoint::letItGoOn);

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode503("createCI_1"))), flow.end());
	}

	@Test
	void walkGivesRunTooLongAndTheErrorOfTheLastTryWhenTheLongestRunTimeEndsWhileTheNextTryWaitsForAFreePlace()
			throws Exception {
		MovedClock clock = new MovedClock(START);
		flow.stopSign().stopAfter(new LongestRunTime(clock, Duration.ofSeconds(40), Duration.ZERO));
		startWithoutAFreePlaceAfterTheWait(new WaitingNode("createCI_1", SHORT));
		flow.awaitTheRest();

		clock.moveTo(START.plusSeconds(41));
		otherNodes.forEach(StopPoint::letItGoOn);

		FlowEnd end = flow.end();
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("run-too-long", "status-code"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(statusCode503("createCI_1"), end.errors().getLast());
		assertTrue(flow.steps().contains("node-ended createCI_1 failed 503"), () -> "the steps " + flow.steps());
	}

	/// A node that asks for a place after the stop would wait for the end of the open requests of other nodes.
	@Test
	void walkEndsTheNodeDuringTheOpenRequestsWhenTheStopEndsItsWaitAndNoPlaceIsFree() throws Exception {
		WaitingNode node = new WaitingNode("createCI_1", LONG);
		startWithoutAFreePlaceAfterTheWait(node);
		node.awaitTheWait();

		flow.stopSign().stopByUser();
		flow.awaitTheStep("node-ended createCI_1 failed 503");

		assertEquals(List.of("node-ended createCI_1 failed 503"), endsOfTheNodes());
		otherNodes.forEach(StopPoint::letItGoOn);
		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode503("createCI_1"))), flow.end());
	}

	@Test
	void walkStartsNoWaitWhenTheStopComesDuringTheRequestBeforeIt() throws Exception {
		StopPoint firstTry = new StopPoint();
		flow.nodes().withAWait("createCI_1", new WaitingNode("createCI_1", LONG).afterTheFirstTry(firstTry));
		flow.start(List.of(new Step("createCI_1")));
		flow.awaitOpen(firstTry);

		flow.stopSign().stopByUser();
		firstTry.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode503("createCI_1"))), flow.end());
	}

	@Test
	void walkLeavesNoInterruptOnTheThreadOfTheNodeWhenTheStopEndsItsWait() throws Exception {
		WaitingNode node = new WaitingNode("createCI_1", LONG);
		flow.nodes().withAWait("createCI_1", node);
		flow.start(List.of(new Step("createCI_1")));
		node.awaitTheWait();

		flow.stopSign().stopByUser();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode503("createCI_1"))), flow.end());
		assertFalse(node.isInterruptedAfterTheWait(), "the thread is interrupted after the wait");
	}

	/// The last of the 20 other nodes is already in the queue when the node gives its place back, so it gets the place first.
	private void startWithoutAFreePlaceAfterTheWait(WaitingNode node) throws Exception {
		StopPoint firstTry = new StopPoint();
		flow.nodes().withAWait("createCI_1", node.afterTheFirstTry(firstTry));
		StopPoint condition = flow.conditions().hold("if_1", () -> new ConditionOutcome.Calculated(true));
		OrderEntry others = new Parallel("parallel_2",
				IntStream.range(0, PLACES).mapToObj(i -> List.<OrderEntry>of(new Step("notify_" + i))).toList());
		flow.start(List.of(new Parallel("parallel_1",
				List.of(List.of(new Step("createCI_1")), List.of(new If("if_1", List.of(others), List.of()))))));
		flow.awaitOpen(firstTry, condition);
		condition.letItGoOn();
		awaitOpenNodes(PLACES - 1);
		flow.awaitTheRest();
		firstTry.letItGoOn();
		awaitOpenNodes(PLACES);
	}

	private void awaitOpenNodes(int number) {
		long start = System.nanoTime();
		while (otherNodes.stream().filter(StopPoint::isReached).count() < number) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					() -> number + " other nodes are open");
			Thread.onSpinWait();
		}
	}

	private List<String> endsOfTheNodes() {
		return flow.steps()
			.stream()
			.filter(step -> step.startsWith("node-ended createCI_1 ") || step.startsWith("node-ended notify_"))
			.toList();
	}

}
