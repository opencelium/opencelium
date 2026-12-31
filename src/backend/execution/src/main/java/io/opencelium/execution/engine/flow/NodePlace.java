package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/// The place of 1 node among the open nodes of its run. Only the thread of the node may use it.
final class NodePlace {

	private final Semaphore openNodes;

	private final StopSign stop;

	private boolean taken;

	NodePlace(Semaphore openNodes, StopSign stop) {
		this.openNodes = openNodes;
		this.stop = stop;
	}

	void take() {
		openNodes.acquireUninterruptibly();
		taken = true;
	}

	/// Also permitted without a place: a node whose wait ended with the run has none.
	void giveBack() {
		if (taken) {
			taken = false;
			openNodes.release();
		}
	}

	/// `false` when the run ends: then no next try starts.
	boolean waitBeforeTheNextTry(Duration length) {
		return waitWithoutThePlace(() -> sleep(length));
	}

	/// Gives the place back for the wait and takes one again. `false` when the run ends. A node in the queue for a
	/// place must not wait for the end of other requests then: at the end of the process, the run would lose its error.
	boolean waitWithoutThePlace(BooleanSupplier wait) {
		giveBack();
		boolean ready = stop.ofTheRequests()
			.resultBeforeTheStop(() -> wait.getAsBoolean() && takeBeforeTheStop())
			.orElse(false);
		// In each case, because only this look counts the next request as prevented.
		return !stop.preventsTheNextEntry() && ready;
	}

	/// A loop, because the timer of a wait can be ahead of the clock of the run.
	private boolean sleep(Duration length) {
		try {
			long end = System.nanoTime() + length.toNanos();
			for (long left = length.toNanos(); left > 0 && !stop.isSet(); left = end - System.nanoTime()) {
				TimeUnit.NANOSECONDS.sleep(Math.min(left, nanosLeftForTheRun()));
			}
			return true;
		}
		catch (InterruptedException interrupted) {
			throw cancellation();
		}
	}

	private boolean takeBeforeTheStop() {
		try {
			while (!taken && !stop.isSet()) {
				taken = openNodes.tryAcquire(nanosLeftForTheRun(), TimeUnit.NANOSECONDS);
			}
			return taken;
		}
		catch (InterruptedException interrupted) {
			throw cancellation();
		}
	}

	private static CancellationException cancellation() {
		Thread.currentThread().interrupt();
		return new CancellationException("The thread was interrupted in the wait of a node.");
	}

	private long nanosLeftForTheRun() {
		return TimeUnit.NANOSECONDS.convert(stop.timeLeft());
	}

}
