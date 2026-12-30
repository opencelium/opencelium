package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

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

	/// `false` when the run ends. A node in the queue for a place must not wait for the end of the open requests of other
	/// nodes then: at the end of the process, the run would lose the error of the node.
	boolean waitBeforeTheNextTry(Duration length) {
		giveBack();
		boolean ready = stop.ofTheRequests().resultBeforeTheStop(() -> waitAndTake(length)).orElse(false);
		// In each case, because only this look counts the next try as prevented.
		return !stop.preventsTheNextEntry() && ready;
	}

	/// The 2 parts are loops, because the timer of a wait can be ahead of the clock of the run.
	private boolean waitAndTake(Duration length) {
		try {
			long end = System.nanoTime() + length.toNanos();
			for (long left = length.toNanos(); left > 0 && !stop.isSet(); left = end - System.nanoTime()) {
				TimeUnit.NANOSECONDS.sleep(Math.min(left, nanosLeftForTheRun()));
			}
			while (!taken && !stop.isSet()) {
				taken = openNodes.tryAcquire(nanosLeftForTheRun(), TimeUnit.NANOSECONDS);
			}
			return taken;
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new CancellationException("The thread was interrupted in the wait before the next try.");
		}
	}

	private long nanosLeftForTheRun() {
		return TimeUnit.NANOSECONDS.convert(stop.timeLeft());
	}

}
