package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeLoops;
import io.opencelium.execution.testsupport.fake.FakeNodes;
import io.opencelium.execution.testsupport.fake.RecordedReports;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The flow of 1 run with fake nodes, conditions and LOOPs, on a virtual thread of its own. So a test sees what the flow
 * does while nodes are open, and a flow that never ends fails the test and does not stop the build. A test uses an object
 * for 1 run.
 * <p>
 * The branches get platform threads, so that {@link #awaitTheWait()} is sure. A virtual thread stops to show its wait in
 * the same step that wakes it, and the end of a platform thread wakes each thread that waits for it before
 * {@link StopPoint#letItGoOnToItsEnd()} returns.
 */
public final class FlowFixture {

	public static final String RUN = "r-81f2";

	private static final long LONGEST_WAIT_SECONDS = 10;

	private final RecordedReports reports = new RecordedReports();

	private final FakeNodes nodes = new FakeNodes(reports);

	private final FakeConditions conditions = new FakeConditions();

	private final FakeLoops loops = new FakeLoops();

	private ThreadFactory branches = Thread.ofPlatform().daemon().factory();

	private final StopSign stop = new StopSign();

	private FutureTask<FlowEnd> end;

	private Thread run;

	private int stepsAtTheOpenPoints;

	/** @param branches makes the thread of each branch of a Parallel; without this call, each one gets a platform thread */
	public FlowFixture withThreadsOfTheBranches(ThreadFactory branches) {
		this.branches = branches;
		return this;
	}

	/** @return the stop sign of the flow, with which the test stops the run as an OpenCelium user does */
	public StopSign stopSign() {
		return stop;
	}

	public FakeNodes nodes() {
		return nodes;
	}

	public FakeConditions conditions() {
		return conditions;
	}

	public FakeLoops loops() {
		return loops;
	}

	public RecordedReports reports() {
		return reports;
	}

	/** @return the lines of {@link RecordedReports#steps()} until now */
	public List<String> steps() {
		return reports.steps();
	}

	/**
	 * @return the lines after the end of the last {@link #awaitOpen}. When each branch had an open node at that moment, they
	 *         show each node that started after it.
	 */
	public List<String> stepsAfterTheOpenPoints() {
		List<String> steps = steps();
		return steps.subList(stepsAtTheOpenPoints, steps.size());
	}

	/** Executes the order to its end. */
	public FlowEnd walk(List<OrderEntry> order) throws Exception {
		start(order);
		return end();
	}

	/** Starts the walk through the order, and does not wait for its end. */
	public void start(List<OrderEntry> order) {
		end = new FutureTask<>(() -> new Flow(RUN, nodes, conditions, loops, reports, branches, stop).walk(order));
		run = Thread.ofVirtual().start(end);
	}

	/** Returns when all points hold a thread at the same time. A walk that ends before that fails the test. */
	public void awaitOpen(StopPoint... points) throws Exception {
		long start = System.nanoTime();
		for (StopPoint point : points) {
			while (!point.isReached()) {
				if (end.isDone()) {
					throw new AssertionError("The flow ended before each point held a thread: " + end());
				}
				assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
						"each point holds a thread");
				Thread.onSpinWait();
			}
		}
		stepsAtTheOpenPoints = steps().size();
	}

	/**
	 * Returns when the thread of the flow waits without a limit. A walk that ends before that fails the test. It shows only
	 * that the thread waits somewhere, and not for which branch. A pause of the flow has a limit, so it is no such wait.
	 * <p>
	 * Directly after {@link StopPoint#letItGoOnToItsEnd()} of a branch, it is no wait for this branch: a flow that waited for
	 * it is awake then. So a flow with nothing else to wait for goes on until its next wait or its end, and the steps after
	 * this call show all that it did.
	 */
	public void awaitTheWait() {
		long start = System.nanoTime();
		while (run.getState() != Thread.State.WAITING) {
			assertFalse(end.isDone(), "the flow ended without a wait");
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS), "the flow waits");
			Thread.onSpinWait();
		}
	}

	/** Waits for the end of the walk, which must give a result in 10 seconds. */
	public FlowEnd end() throws Exception {
		return end.get(LONGEST_WAIT_SECONDS, TimeUnit.SECONDS);
	}

	/** @return the error of a request of the node that got the status code 404 */
	public static ReportedError statusCode404(String alias) {
		return statusCode404(alias, List.of());
	}

	public static ReportedError statusCode404(String alias, List<Integer> rounds) {
		return new ReportedError(alias, "/draft/nodes/" + alias, "status-code", null, null, null, null, null, 404, null,
				"The external system gave the status code 404.", rounds);
	}

}
