package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.RunWait;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode503;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The first try of the node gets the status code 503, and the node then asks the flow for 1 wait. When the run goes on, the
/// second try gets the status code 201. Else the node ends with the error of the first try, as the action of a node does.
public final class WaitingNode implements Function<RunWait, NodeOutcome> {

	private static final long LONGEST_WAIT_SECONDS = 10;

	private final String alias;

	private final Duration length;

	private Runnable afterTheFirstTry = () -> {
	};

	private Runnable inTheNextTry = () -> {
	};

	private boolean continues;

	private volatile Thread thread;

	private volatile boolean interruptedAfterTheWait;

	public WaitingNode(String alias, Duration length) {
		this.alias = alias;
		this.length = length;
	}

	/// The step occurs before the node asks for the wait. The node has its place then.
	public WaitingNode afterTheFirstTry(Runnable step) {
		this.afterTheFirstTry = step;
		return this;
	}

	public WaitingNode inTheNextTry(Runnable step) {
		this.inTheNextTry = step;
		return this;
	}

	/// The node has the `onError` `continue`.
	public WaitingNode withContinue() {
		this.continues = true;
		return this;
	}

	@Override
	public NodeOutcome apply(RunWait wait) {
		afterTheFirstTry.run();
		thread = Thread.currentThread();
		boolean theRunGoesOn = wait.beforeTheNextTry(length);
		interruptedAfterTheWait = Thread.currentThread().isInterrupted();
		if (theRunGoesOn) {
			inTheNextTry.run();
			return new NodeOutcome.Done(201, 1);
		}
		ReportedError error = statusCode503(alias);
		return continues ? new NodeOutcome.FailedAndContinues(503, error) : new NodeOutcome.Failed(503, List.of(error));
	}

	public void awaitTheWait() {
		long start = System.nanoTime();
		while (!waits(thread)) {
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					() -> "the node " + alias + " waits before its next try");
			Thread.onSpinWait();
		}
	}

	private static boolean waits(Thread thread) {
		return thread != null
				&& (thread.getState() == Thread.State.TIMED_WAITING || thread.getState() == Thread.State.WAITING);
	}

	/// An interrupt that stays on the thread would end the next request or report on it.
	public boolean isInterruptedAfterTheWait() {
		return interruptedAfterTheWait;
	}

}
