package io.opencelium.execution.engine.flow;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run has 20 open nodes or less at the same time, so 1 large workflow does not take all connections of the application:
 * <ul>
 * <li>A script node is an open node too, because it holds the values of its inputs while it waits for the script
 * engine.</li>
 * <li>The next node waits without an error and without a report of its start, until an open node ends.</li>
 * <li>A node that waits during an error does not start, also when the error is a fault outside the action of a node. The run
 * still comes to its end. The same applies to a stop by an OpenCelium user, and the run is then stopped.</li>
 * <li>A Parallel is no open node. So the branches of many Parallels cannot wait for each other for all time.</li>
 * </ul>
 */
class OpenNodesTest {

	private static final int LONGEST_WAIT_SECONDS = 10;

	private static final FlowEnd COMPLETED = new FlowEnd(RunEndState.COMPLETED, List.of());

	private final FlowFixture flow = new FlowFixture();

	/** The thread of each branch, in the order of the branches. */
	private final List<Thread> threads = new CopyOnWriteArrayList<>();

	/** The point of each node, which holds it open. */
	private final Map<String, StopPoint> points = new ConcurrentHashMap<>();

	@Test
	void walkStartsTheNextNodeOnlyAfterTheEndOfAnOpenOneWhenAParallelHas25Branches() throws Exception {
		startWithOpenNodes(25, _ -> new NodeOutcome.Done(200));

		Set<String> open = openNodes();
		assertEquals(20, open.size(), "the open nodes");
		assertEquals(20, started().size(), "the nodes with a report of their start");

		points.get(open.iterator().next()).letItGoOn();
		awaitStarted(21);
		awaitTheWaitOfEachOpenBranch();
		assertEquals(21, started().size(), "the nodes with a report of their start after the end of 1 node");

		points.values().forEach(StopPoint::letItGoOn);
		assertEquals(COMPLETED, flow.end());
		assertEquals(25, started().size(), "the nodes with a report of their start at the end");
	}

	@Test
	void walkStartsNoWaitingNodeAndEndsWhenAnOpenNodeFails() throws Exception {
		Set<String> failing = ConcurrentHashMap.newKeySet();
		startWithOpenNodes(25, alias -> failing.contains(alias)
				? new NodeOutcome.Failed(404, List.of(statusCode404(alias))) : new NodeOutcome.Done(200));
		Set<String> open = openNodes();
		assertEquals(20, open.size(), "the open nodes");
		String failed = open.iterator().next();
		failing.add(failed);

		points.get(failed).letItGoOn();
		awaitTheStep("node-ended " + failed + " failed 404");
		points.values().forEach(StopPoint::letItGoOn);

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404(failed))), flow.end());
		assertEquals(open, started(), "the nodes that started");
	}

	/** The scripts and the requests have the 20 places together. */
	@Test
	void walkStartsNoMoreThan20NodesWhenHalfOfThe30BranchesHaveAScript() throws Exception {
		List<List<OrderEntry>> branches = IntStream.range(0, 30)
			.mapToObj(i -> List.<OrderEntry>of(i % 2 == 0 ? new Script("notify_" + i) : new Step("notify_" + i)))
			.toList();
		startWithOpenNodes(new Parallel("parallel_1", branches), _ -> new NodeOutcome.Done(null));

		assertEquals(20, openNodes().size(), "the open nodes");
		assertEquals(20, started().size(), "the nodes with a report of their start");

		points.values().forEach(StopPoint::letItGoOn);
		assertEquals(COMPLETED, flow.end());
		assertEquals(30, started().size(), "the nodes with a report of their start at the end");
	}

	/** No entry comes after a node, so only the 5 waiting nodes show that the stop prevented something. */
	@Test
	void walkGivesStoppedAndStartsNoWaitingNodeWhenTheUserStopsTheRunDuringTheWait() throws Exception {
		StopSign stop = flow.stopSign();
		startWithOpenNodes(25, _ -> new NodeOutcome.Done(200));
		Set<String> open = openNodes();
		assertEquals(20, open.size(), "the open nodes");

		stop.stopByUser();
		points.values().forEach(StopPoint::letItGoOn);

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of()), flow.end());
		assertEquals(open, started(), "the nodes that started");
	}

	/**
	 * The memory of the JVM is not sufficient for the report of the first start, so the fault is outside the action of a node.
	 * The other 19 nodes stay open until the thread with the fault ends, so each start after them is one of a waiting node.
	 */
	@Test
	void walkStartsNoWaitingNodeWhenAnOpenNodeHasAFaultOutsideItsAction() throws Exception {
		StopPoint fault = new StopPoint();
		AtomicBoolean isFirst = new AtomicBoolean(true);
		aliases(25).forEach(alias -> flow.reports().atTheStartOfTheNode(alias, () -> {
			if (isFirst.getAndSet(false)) {
				fault.run();
				throw new OutOfMemoryError("No space.");
			}
		}));
		startWithOpenNodes(25, _ -> new NodeOutcome.Done(200));
		Set<String> open = openNodes();
		assertEquals(19, open.size(), "the open nodes beside the one with the fault");

		fault.letItGoOnToItsEnd();
		points.values().forEach(StopPoint::letItGoOn);

		FlowEnd end = flow.end();
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("internal-error"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(open, started(), "the nodes that started");
	}

	/** The memory of the JVM is not sufficient for the report of each start. The first 20 faults come together. */
	@Test
	void walkEndsWhenEachOpenNodeHasAFaultOutsideItsAction() throws Exception {
		CountDownLatch open = new CountDownLatch(20);
		aliases(21).forEach(alias -> flow.reports().atTheStartOfTheNode(alias, () -> {
			open.countDown();
			await(open);
			throw new OutOfMemoryError("No space.");
		}));

		FlowEnd end = flow.walk(List.of(parallelOf(aliases(21))));

		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(Collections.nCopies(20, "internal-error"), end.errors().stream().map(ReportedError::code).toList());
	}

	/** Each of the 25 branches has a Parallel with 2 nodes. */
	@Test
	void walkCompletesWhenMoreThan20BranchesHaveAParallel() throws Exception {
		List<List<OrderEntry>> branches = IntStream.range(0, 25)
			.mapToObj(i -> List.<OrderEntry>of(new Parallel("parallel_" + i,
					List.of(List.of(new Step("notify_" + i)), List.of(new Step("closeTicket_" + i))))))
			.toList();

		assertEquals(COMPLETED, flow.walk(List.of(new Parallel("parallel_outer", branches))));

		assertEquals(50, flow.steps().stream().filter(step -> step.endsWith(" done 200")).count(), "the done nodes");
	}

	/** Starts a Parallel with 1 node in each branch, and returns when each branch waits: in its node, or before it. */
	private void startWithOpenNodes(int branches, Function<String, NodeOutcome> outcome) {
		startWithOpenNodes(parallelOf(aliases(branches)), outcome);
	}

	/** @param parallel has 1 node in each branch, with the alias of {@link #aliases} */
	private void startWithOpenNodes(Parallel parallel, Function<String, NodeOutcome> outcome) {
		int branches = parallel.branches().size();
		aliases(branches).forEach(alias -> points.put(alias, flow.nodes().hold(alias, () -> outcome.apply(alias))));
		flow.withThreadsOfTheBranches(work -> {
			Thread thread = Thread.ofPlatform().daemon().unstarted(work);
			threads.add(thread);
			return thread;
		});
		flow.start(List.of(parallel));
		until(() -> threads.size() == branches, "each branch has its thread");
		awaitTheWaitOfEachOpenBranch();
	}

	private void awaitTheWaitOfEachOpenBranch() {
		until(() -> threads.stream()
			.map(Thread::getState)
			.allMatch(state -> state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING
					|| state == Thread.State.TERMINATED),
				"each branch waits or is at its end");
	}

	private Set<String> openNodes() {
		return points.entrySet()
			.stream()
			.filter(point -> point.getValue().isReached())
			.map(Map.Entry::getKey)
			.collect(Collectors.toSet());
	}

	/** @return the alias of each node with a report of its start, without the Parallel */
	private Set<String> started() {
		return flow.steps()
			.stream()
			.filter(step -> step.startsWith("node-started notify_"))
			.map(step -> step.substring("node-started ".length()))
			.collect(Collectors.toSet());
	}

	private void awaitStarted(int number) {
		until(() -> started().size() >= number, number + " nodes started");
	}

	private void awaitTheStep(String step) {
		until(() -> flow.steps().contains(step), step);
	}

	private static List<String> aliases(int number) {
		return IntStream.range(0, number).mapToObj(i -> "notify_" + i).toList();
	}

	private static Parallel parallelOf(List<String> aliases) {
		return new Parallel("parallel_1", aliases.stream().map(alias -> List.<OrderEntry>of(new Step(alias))).toList());
	}

	private static void until(BooleanSupplier condition, String description) {
		long start = System.nanoTime();
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), description);
			Thread.onSpinWait();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS), "20 nodes are open together");
		}
		catch (InterruptedException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
