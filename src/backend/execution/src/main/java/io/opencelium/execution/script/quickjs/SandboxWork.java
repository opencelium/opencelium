package io.opencelium.execution.script.quickjs;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.path.MemoryBudget.Portion;
import io.opencelium.execution.script.ScriptCheck;

/**
 * The work of 1 code in a sandbox. Its caller first takes the memory for it, and then gives it to a thread.
 * <p>
 * The memory comes back exactly 1 time. A sandbox that nobody waits for any more still needs its memory until it has really
 * ended, so its thread gives the memory back. Work that no thread started gives it back in {@link #stop()}.
 */
final class SandboxWork extends FutureTask<ScriptCheck> {

	/** Opens when the sandbox starts, or when the work ends without a start. */
	private final CountDownLatch startOrEnd;

	/** The one that takes the memory out of this reference gives it back. */
	private final AtomicReference<Portion> memory = new AtomicReference<>();

	/**
	 * @param preparation the work of the thread before the sandbox, which is a part of the wait of the caller
	 * @param sandbox     the work in the sandbox
	 */
	SandboxWork(Runnable preparation, Callable<ScriptCheck> sandbox) {
		this(preparation, sandbox, new CountDownLatch(1));
	}

	private SandboxWork(Runnable preparation, Callable<ScriptCheck> sandbox, CountDownLatch startOrEnd) {
		super(() -> {
			preparation.run();
			startOrEnd.countDown();
			return sandbox.call();
		});
		this.startOrEnd = startOrEnd;
	}

	/**
	 * Waits for the memory of the sandbox. The caller calls it before it gives the work to a thread.
	 *
	 * @param nanos the longest wait, in nanoseconds; 0 for no wait
	 * @return {@code false} when the memory was not free in this time
	 */
	boolean getsMemory(MemoryBudget budget, long bytes, long nanos) throws InterruptedException {
		memory.set(budget.take(bytes, nanos).orElse(null));
		return memory.get() != null;
	}

	/**
	 * Waits for the start of the sandbox on a thread.
	 *
	 * @param nanos the longest wait, in nanoseconds
	 * @return {@code false} when no thread was free in this time; {@code true} also for work that ended without a start
	 */
	boolean startsOrEnds(long nanos) throws InterruptedException {
		return startOrEnd.await(nanos, TimeUnit.NANOSECONDS);
	}

	/** Does the work on the current thread; nothing after {@link #stop()}. */
	@Override
	public void run() {
		try (Portion taken = memory.getAndSet(null)) {
			if (taken != null) {
				super.run();
			}
		}
	}

	/**
	 * Interrupts the work, or ends it before its start. A caller that waits for it does not wait any longer. This changes
	 * nothing for work with a result, and a second call has no effect.
	 */
	void stop() {
		cancel(true);
		// Only work that no thread started still has its memory here.
		Portion unused = memory.getAndSet(null);
		if (unused != null) {
			unused.close();
		}
	}

	@Override
	protected void done() {
		startOrEnd.countDown();
	}

}
