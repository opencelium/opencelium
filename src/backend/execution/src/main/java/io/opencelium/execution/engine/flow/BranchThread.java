package io.opencelium.execution.engine.flow;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadFactory;

final class BranchThread implements Runnable {

	private final Runnable work;

	/** Never ends with an exception, because the JVM needs memory to keep one in it. */
	private final CompletableFuture<Void> end = new CompletableFuture<>();

	private volatile Throwable failure;

	private boolean begun;

	BranchThread(Runnable work) {
		this.work = work;
	}

	void start(ThreadFactory threads) {
		try {
			threads.newThread(this).start();
		}
		catch (RuntimeException | Error noThread) {
			// The JVM can give a virtual thread to its scheduler and fail after that. The branch then executes, and
			// run() gives its end.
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

	private synchronized boolean begin() {
		boolean first = !begun;
		begun = true;
		return first;
	}

	/**
	 * Must return only after the end of the branch and throw nothing, also when the JVM has no memory: a run that ends
	 * before a branch deletes its values during an open request.
	 */
	void awaitTheEnd() {
		while (!end.isDone()) {
			try {
				// Before the wait, so that the branch gets the processor also when each wait fails.
				Thread.yield();
				end.join();
			}
			catch (RuntimeException | Error noWait) {
				// The JVM had no memory for the wait, and the branch did not end.
			}
		}
	}

	Optional<Throwable> failure() {
		return Optional.ofNullable(failure);
	}

}
