package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

/**
 * The script engine with QuickJS in a sandbox. It is no Spring component, because core makes it only in the self-host mode
 * and a worker makes none.
 * <p>
 * A check runs on 1 of a fixed number of platform threads, and its caller waits for the result. The caller can be 1 of very
 * many threads of requests, so it does not examine the code itself: the threads limit the processors and the memory that
 * all checks use at the same time. The time limit of a check is {@link #TIME_LIMIT}, and {@link QuickJsCompiler} has the
 * memory limit. The caller measures the time and interrupts the check at the limit, and QuickJS sees the interrupt. The
 * interrupt stays with its check: the thread starts the next check without it.
 * <p>
 * The first check of a process is slow, because the JVM loads the sandbox. So a thread compiles a small fixed code before
 * its check until this was successful 1 time. That time is a part of the wait for a thread and not of the check.
 * <p>
 * The pool and the clock of the wait are collaborators that a constructor gets, so that a test controls them. The time
 * limit of a check does not use this clock: it stops a real calculation of QuickJS on a real thread, so only real time can
 * measure it.
 */
public final class QuickJsScriptEngine implements ScriptEngine, RunScriptEngine, AutoCloseable {

	private static final Log LOG = LogFactory.getLog(QuickJsScriptEngine.class);

	/** The longest time for the check of 1 code. */
	private static final Duration TIME_LIMIT = Duration.ofSeconds(1);

	/** The part of the memory of the process that all checks together can use: an eighth. */
	private static final int PART_OF_THE_MEMORY = 8;

	/**
	 * The stack of a thread. Code with many levels needs up to 24 MB before the sandbox ends the check at its own limit. A
	 * smaller stack ends it earlier, at a depth that changes with the state of the JVM: the same code would be correct in
	 * 1 check and too deep in the next one.
	 */
	private static final long STACK_BYTES = 64L * 1024 * 1024;

	/** A thread without a check ends after this time, because its stack keeps the memory of the deepest code. */
	private static final Duration IDLE_TIME = Duration.ofMinutes(1);

	private static final String SMALL_CODE = "return 5;";

	private static final String STOPPED = "The check of a script was stopped before its end.";

	private final ThreadPoolExecutor threads;

	private final LongSupplier nanoTime;

	private volatile boolean sandboxIsLoaded;

	/** Makes the script engine with the number of threads for this process. */
	public QuickJsScriptEngine() {
		this(poolSize(Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory()));
	}

	/**
	 * Makes the script engine for a process with this size.
	 * <p>
	 * A script and a check take their memory first, and then they wait for a free thread. The memory goes to the calls in
	 * their order, also when a later call needs less and its memory is free. So many small scripts cannot hold back a large
	 * one without an end.
	 *
	 * @param processors   the number of processors of the process
	 * @param maxHeapBytes the largest memory of the process. All scripts and all checks at the same time use an eighth of it
	 *                     or less, also with higher limits, but 1 script can always use 32 MB.
	 */
	QuickJsScriptEngine(int processors, long maxHeapBytes) {
		throw new UnsupportedOperationException();
	}

	/** @param threads the number of checks that run at the same time */
	QuickJsScriptEngine(int threads) {
		this(fixedPool(threads), System::nanoTime);
	}

	/**
	 * @param threads  the threads of all checks, a pool of {@link #fixedPool}. {@link #close()} closes it.
	 * @param nanoTime the clock that measures how long a caller waits for a thread, which gives nanoseconds as
	 *                 {@link System#nanoTime()} does. Each check reads it 2 times: at the start and at the end of its wait.
	 */
	QuickJsScriptEngine(ThreadPoolExecutor threads, LongSupplier nanoTime) {
		this.threads = threads;
		this.nanoTime = nanoTime;
	}

	/**
	 * Makes a pool of daemon platform threads {@code script-check-N} with the stack that a check needs. The pool cancels a
	 * check that comes after its close, so that the caller of this check does not wait.
	 *
	 * @param threads the largest number of threads at the same time
	 */
	static ThreadPoolExecutor fixedPool(int threads) {
		// A thread keeps nothing of the request that starts it, for example its OpenCelium user.
		ThreadFactory factory = Thread.ofPlatform()
			.name("script-check-", 1)
			.daemon()
			.stackSize(STACK_BYTES)
			.inheritInheritableThreadLocals(false)
			.factory();
		ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, IDLE_TIME.toSeconds(), TimeUnit.SECONDS,
				new LinkedBlockingQueue<>(), factory, (check, _) -> cancel(check));
		pool.allowCoreThreadTimeOut(true);
		return pool;
	}

	/**
	 * @param processors   the number of processors of the process
	 * @param maxHeapBytes the largest memory of the process
	 * @return the number of threads: the memory limits of all of them together are an eighth of the memory or less, with 1
	 *         thread as the minimum and 1 thread for each processor as the maximum
	 */
	static int poolSize(int processors, long maxHeapBytes) {
		return Math.clamp(maxHeapBytes / PART_OF_THE_MEMORY / QuickJsCompiler.MEMORY_LIMIT_BYTES, 1, processors);
	}

	@Override
	public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
		// The end of the wait for a thread: the check starts, or it ends without a start.
		CountDownLatch startOrEnd = new CountDownLatch(1);
		FutureTask<ScriptCheck> check = new FutureTask<>(() -> {
			loadSandbox();
			startOrEnd.countDown();
			return QuickJsCompiler.examine(code, inputs);
		}) {

			@Override
			protected void done() {
				startOrEnd.countDown();
			}

		};
		threads.execute(check);
		try {
			ScriptCheck result = endsInTime(startOrEnd, wait) ? resultOf(check) : new ScriptCheck.NoFreeThread();
			if (Thread.interrupted()) {
				throw new InterruptedException();
			}
			return result;
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
			throw new CancellationException(STOPPED);
		}
		finally {
			// A check that nobody waits for leaves its thread or the queue. This changes nothing for a check with a result.
			check.cancel(true);
			threads.remove(check);
		}
	}

	@Override
	public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits) {
		throw new UnsupportedOperationException();
	}

	/** Ends the threads. A caller that waits for a thread or for the end of its check does not wait any longer. */
	@Override
	public void close() {
		threads.shutdownNow().forEach(QuickJsScriptEngine::cancel);
	}

	/** Waits for a thread, and takes the time from the budget. */
	private boolean endsInTime(CountDownLatch waitForAThread, WaitBudget wait) throws InterruptedException {
		long start = nanoTime.getAsLong();
		try {
			return waitForAThread.await(wait.remaining().toNanos(), TimeUnit.NANOSECONDS);
		}
		finally {
			wait.take(Duration.ofNanos(nanoTime.getAsLong() - start));
		}
	}

	private ScriptCheck resultOf(Future<ScriptCheck> check) throws InterruptedException {
		try {
			return check.get(TIME_LIMIT.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException _) {
			return new ScriptCheck.AboveLimit();
		}
		catch (ExecutionException ex) {
			if (threads.isShutdown()) {
				throw new CancellationException(STOPPED);
			}
			throw failure(ex.getCause());
		}
	}

	/**
	 * The text of the failure and the text of its cause can hold the code, so only their classes go into the log and to the
	 * caller. The class of the cause can be the real reason, because an exception of the sandbox can wrap a
	 * different exception.
	 */
	private static IllegalStateException failure(Throwable failure) {
		Throwable cause = failure.getCause();
		String message = "The check of a script failed with an exception of the class " + failure.getClass().getName()
				+ (cause == null ? "." : " and a cause of the class " + cause.getClass().getName() + ".");
		LOG.error(message);
		return new IllegalStateException(message);
	}

	private void loadSandbox() {
		if (!sandboxIsLoaded) {
			QuickJsCompiler.examine(SMALL_CODE, List.of());
			sandboxIsLoaded = true;
		}
	}

	/** Ends the wait of the caller of a check that gets no thread any more. */
	private static void cancel(Runnable check) {
		((Future<?>) check).cancel(false);
	}

}
