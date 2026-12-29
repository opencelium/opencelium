package io.opencelium.execution.script.quickjs;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.MemoryBudget.Portion;

final class SandboxWork<T> extends FutureTask<T> {

	private final CountDownLatch startOrEnd;

	/** Who takes it out gives it back, so {@link #stop()} never gives back the memory of a sandbox that still works. */
	private final AtomicReference<Portion> memory = new AtomicReference<>();

	SandboxWork(Runnable preparation, Callable<T> sandbox) {
		this(preparation, sandbox, new CountDownLatch(1));
	}

	private SandboxWork(Runnable preparation, Callable<T> sandbox, CountDownLatch startOrEnd) {
		super(() -> {
			// Before the time limit starts: the first sandbox of a process is slow, because the JVM loads its classes.
			preparation.run();
			startOrEnd.countDown();
			return sandbox.call();
		});
		this.startOrEnd = startOrEnd;
	}

	boolean getsMemory(MemoryBudget budget, long bytes, long nanos) throws InterruptedException {
		memory.set(budget.take(bytes, nanos).orElse(null));
		return memory.get() != null;
	}

	boolean startsOrEnds(long nanos) throws InterruptedException {
		return startOrEnd.await(nanos, TimeUnit.NANOSECONDS);
	}

	@Override
	public void run() {
		try (Portion taken = memory.getAndSet(null)) {
			if (taken != null) {
				super.run();
			}
		}
	}

	void stop() {
		cancel(true);
		Portion unused = memory.getAndSet(null);
		if (unused != null) {
			unused.close();
		}
	}

	/** Also for work that ends without a start, so that its caller does not wait any longer. */
	@Override
	protected void done() {
		startOrEnd.countDown();
	}

}
