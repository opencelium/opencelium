package io.opencelium.execution.engine.flow;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadFactory;

/**
 * The thread of 1 branch of a Parallel, with an end that the thread of the Parallel can wait for in each case. A run that
 * ends before one of its branches deletes its values during an open request. So the wait for a branch must not fail, also
 * when the JVM has no memory for the start of the thread, for the wait, or for the exception of the branch.
 */
final class BranchThread implements Runnable {

	private final Runnable work;

	/** Never ends with an exception, because the JVM needs memory to keep one in it. {@link #failure} has the exception. */
	private final CompletableFuture<Void> end = new CompletableFuture<>();

	private volatile Throwable failure;

	/** Guarded by this object. */
	private boolean begun;

	/** @param work the full work of the branch */
	BranchThread(Runnable work) {
		this.work = work;
	}

	/**
	 * Starts the thread. When this fails, the branch has its end already and never executes. The only exception is a thread
	 * that began before the failure: the JVM can give a virtual thread to its scheduler and fail after that. The end then
	 * comes after the work, as for each other branch.
	 */
	void start(ThreadFactory threads) {
		try {
			threads.newThread(this).start();
		}
		catch (RuntimeException | Error noThread) {
			if (begin()) {
				end.complete(null);
			}
			throw noThread;
		}
	}

	@Override
	public void run() {
		if (!begin()) {
			return;
		}
		try {
			work.run();
		}
		catch (RuntimeException | Error thrown) {
			failure = thrown;
		}
		finally {
			end.complete(null);
		}
	}

	/** @return {@code true} for the first call: only this caller gives the branch its end */
	private synchronized boolean begin() {
		boolean first = !begun;
		begun = true;
		return first;
	}

	/**
	 * Returns only after the end of the branch, and throws nothing. An interrupt does not end the wait, and the thread keeps
	 * its interrupt flag.
	 */
	void awaitTheEnd() {
		while (!end.isDone()) {
			try {
				// Before the wait, so that the branch gets the processor also when each wait fails.
				Thread.yield();
				end.join();
			}
			catch (RuntimeException | Error noWait) {
				// The JVM had no memory for the wait. The branch did not end, so the next look follows.
			}
		}
	}

	/** @return the exception or the error of the work; empty for work without one, and before the end */
	Optional<Throwable> failure() {
		return Optional.ofNullable(failure);
	}

}
