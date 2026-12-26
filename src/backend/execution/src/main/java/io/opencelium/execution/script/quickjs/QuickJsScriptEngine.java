package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.execution.path.MemoryBudget;
import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

/**
 * The script engine with QuickJS in a sandbox, for the check of a code at a save and for the scripts of the runs. It is no
 * Spring component, because core makes it only in the self-host mode and a worker makes none.
 * <p>
 * A sandbox works on 1 of a fixed number of platform threads, and its caller waits for the result. The caller can be 1 of
 * very many threads of requests and of runs, so it does not examine the code itself: the threads limit the processors that
 * all sandboxes use at the same time. The caller measures the time and interrupts the sandbox at the limit, and QuickJS
 * sees the interrupt. The interrupt stays with its sandbox: the thread starts the next one without it.
 * <p>
 * All sandboxes at the same time have an eighth of the memory of the process or less. A caller first takes the full memory
 * limit of its sandbox, {@value #MEMORY_OF_A_CHECK_MB} MB for a check and the limit of the run for a script, and then it
 * waits for a free thread. The memory goes to the calls in their order, also when a later call needs less and its memory is
 * free. So many small scripts cannot hold back a large one without an end.
 * <p>
 * The first sandbox of a process is slow, because the JVM loads its classes. So a thread compiles a small fixed code before
 * its work until this was successful 1 time. That time is a part of the wait for a thread and not of the sandbox.
 * <p>
 * The pool and the clock of the waits are collaborators that a constructor gets, so that a test controls them. The time
 * limit of a sandbox does not use this clock: it stops a real calculation of QuickJS on a real thread, so only real time can
 * measure it.
 */
public final class QuickJsScriptEngine implements ScriptEngine, RunScriptEngine, AutoCloseable {

	private static final Log LOG = LogFactory.getLog(QuickJsScriptEngine.class);

	/** The longest time for the check of 1 code. */
	private static final Duration TIME_OF_A_CHECK = Duration.ofSeconds(1);

	/** The memory for the check of 1 code. 1 script can always have it too, also in a process with little memory. */
	private static final int MEMORY_OF_A_CHECK_MB = 32;

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	private static final long MEMORY_OF_A_CHECK_BYTES = MEMORY_OF_A_CHECK_MB * BYTES_OF_1_MB;

	/** The part of the memory of the process that all sandboxes together can use: an eighth. */
	private static final int PART_OF_THE_MEMORY = 8;

	/**
	 * The stack of a thread. Code with many levels needs up to 24 MB before the sandbox ends the check at its own limit. A
	 * smaller stack ends it earlier, at a depth that changes with the state of the JVM: the same code would be correct in
	 * 1 check and too deep in the next one.
	 */
	private static final long STACK_BYTES = 64L * 1024 * 1024;

	/** A thread without work ends after this time, because its stack keeps the memory of the deepest code. */
	private static final Duration IDLE_TIME = Duration.ofMinutes(1);

	private static final String SMALL_CODE = "return 5;";

	private static final String STOPPED = "The work on a script was stopped before its end.";

	private final ThreadPoolExecutor threads;

	private final LongSupplier nanoTime;

	/** The memory of all sandboxes together, which is also the most that 1 of them can have. */
	private final long memoryBytes;

	private final MemoryBudget memory;

	private volatile boolean sandboxIsLoaded;

	/** Makes the script engine for this process. */
	public QuickJsScriptEngine() {
		this(Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory());
	}

	/**
	 * Makes the script engine for a process with this size.
	 *
	 * @param processors   the number of processors of the process
	 * @param maxHeapBytes the largest memory of the process. All scripts and all checks at the same time use an eighth of it
	 *                     or less, also with higher limits, but 1 script can always use 32 MB.
	 */
	QuickJsScriptEngine(int processors, long maxHeapBytes) {
		this(fixedPool(poolSize(processors, maxHeapBytes)), System::nanoTime,
				Math.max(maxHeapBytes / PART_OF_THE_MEMORY, MEMORY_OF_A_CHECK_BYTES));
	}

	/** @param threads the number of checks that run at the same time; each of them has its memory */
	QuickJsScriptEngine(int threads) {
		this(fixedPool(threads), System::nanoTime);
	}

	/**
	 * Makes a script engine that has the memory of 1 check for each thread.
	 *
	 * @param threads  the threads of all sandboxes, a pool of {@link #fixedPool}. {@link #close()} closes it.
	 * @param nanoTime the clock that measures how long a caller waits, which gives nanoseconds as {@link System#nanoTime()}
	 *                 does. Each check reads it 2 times for its wait for a thread: at the start and at the end. Only a check
	 *                 whose memory is not free reads it 2 times more.
	 */
	QuickJsScriptEngine(ThreadPoolExecutor threads, LongSupplier nanoTime) {
		this(threads, nanoTime, threads.getMaximumPoolSize() * MEMORY_OF_A_CHECK_BYTES);
	}

	private QuickJsScriptEngine(ThreadPoolExecutor threads, LongSupplier nanoTime, long memoryBytes) {
		this.threads = threads;
		this.nanoTime = nanoTime;
		this.memoryBytes = memoryBytes;
		this.memory = new MemoryBudget(memoryBytes);
	}

	/**
	 * Makes a pool of daemon platform threads {@code script-N} with the stack that a sandbox needs. The pool stops work that
	 * comes after its close, so that the caller of this work does not wait.
	 *
	 * @param threads the largest number of threads at the same time
	 */
	static ThreadPoolExecutor fixedPool(int threads) {
		// A thread keeps nothing of the request that starts it, for example its OpenCelium user.
		ThreadFactory factory = Thread.ofPlatform()
			.name("script-", 1)
			.daemon()
			.stackSize(STACK_BYTES)
			.inheritInheritableThreadLocals(false)
			.factory();
		ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, IDLE_TIME.toSeconds(), TimeUnit.SECONDS,
				new LinkedBlockingQueue<>(), factory, (work, _) -> stop(work));
		pool.allowCoreThreadTimeOut(true);
		return pool;
	}

	/**
	 * @param processors   the number of processors of the process
	 * @param maxHeapBytes the largest memory of the process
	 * @return the number of threads: as many as the checks that can have their memory at the same time, with 1 thread as
	 *         the minimum and 1 thread for each processor as the maximum. No sandbox has less memory than a check.
	 */
	static int poolSize(int processors, long maxHeapBytes) {
		return Math.clamp(maxHeapBytes / PART_OF_THE_MEMORY / MEMORY_OF_A_CHECK_BYTES, 1, processors);
	}

	@Override
	public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
		return switch (inASandbox(() -> QuickJsCompiler.compile(code, inputs, MEMORY_OF_A_CHECK_BYTES),
				MEMORY_OF_A_CHECK_BYTES, TIME_OF_A_CHECK, wait)) {
			case WorkResult.Done(CompileResult.Compiled _) -> new ScriptCheck.Correct();
			case WorkResult.Done(CompileResult.Incorrect(ScriptCheck.Incorrect error)) -> error;
			case WorkResult.Done(CompileResult.AboveLimit _), WorkResult.AboveTime() -> new ScriptCheck.AboveLimit();
			case WorkResult.NotStarted() -> new ScriptCheck.NoFreeThread();
		};
	}

	@Override
	public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait) {
		long scriptBytes = memoryOfAScript(limits);
		return switch (inASandbox(() -> QuickJsCompiler.compile(code, inputs, scriptBytes), scriptBytes,
				limits.maxScriptTime(), wait)) {
			case WorkResult.Done(CompileResult.Compiled(byte[] bytecode)) ->
				new ScriptPreparation.Prepared(new QuickJsScript(bytecode, limits));
			case WorkResult.Done(CompileResult.Incorrect(ScriptCheck.Incorrect(_, Integer line))) ->
				new ScriptPreparation.Incorrect(line);
			case WorkResult.Done(CompileResult.AboveLimit _), WorkResult.AboveTime() ->
				new ScriptPreparation.AboveLimit();
			case WorkResult.NotStarted() -> new ScriptPreparation.NoFreeThread();
		};
	}

	/** The thread of the sandbox asks for the inputs, so a script that waits for its memory holds no text of them. */
	@Override
	public ScriptOutcome run(PreparedScript script, LongFunction<Optional<String>> inputs) {
		if (!(script instanceof QuickJsScript(byte[] bytecode, ScriptLimits limits))) {
			throw new IllegalArgumentException("This script engine did not prepare the script.");
		}
		long scriptBytes = memoryOfAScript(limits);
		return switch (inASandbox(() -> QuickJsRun.of(bytecode, inputs, scriptBytes), scriptBytes,
				limits.maxScriptTime(), WaitBudget.withoutALimit())) {
			case WorkResult.Done(RunResult.Ended(ScriptOutcome outcome)) -> outcome;
			case WorkResult.Done(RunResult.AboveMemory _) -> aboveTheMemory(limits);
			case WorkResult.AboveTime() -> new ScriptOutcome.AboveLimit(Limit.TIME, limits.maxScriptSeconds());
			case WorkResult.NotStarted() ->
				throw new IllegalStateException("A script that can wait without a limit did not start.");
		};
	}

	@Override
	public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs) {
		throw new UnsupportedOperationException();
	}

	/** Names the limit that a higher value helps: with little memory in the process, a higher setting changes nothing. */
	private ScriptOutcome aboveTheMemory(ScriptLimits limits) {
		return limits.maxScriptMemoryBytes() <= memoryBytes
				? new ScriptOutcome.AboveLimit(Limit.MEMORY, limits.maxScriptMemoryMb())
				: new ScriptOutcome.AboveLimit(Limit.PROCESS_MEMORY, Math.toIntExact(memoryBytes / BYTES_OF_1_MB));
	}

	/** A process with little memory gives a script less than the limit of the run. */
	private long memoryOfAScript(ScriptLimits limits) {
		return Math.min(limits.maxScriptMemoryBytes(), memoryBytes);
	}

	/**
	 * Does work in a sandbox and waits for its end.
	 *
	 * @param sandbox   the work, on a thread of the pool
	 * @param bytes     the memory that the work takes from the memory of all sandboxes, {@link #memoryBytes} or less
	 * @param timeLimit the longest time of the work
	 * @param wait      the time that the caller can wait for the memory and for a thread; the method takes both waits from
	 *                  it
	 */
	private <T> WorkResult<T> inASandbox(Callable<T> sandbox, long bytes, Duration timeLimit, WaitBudget wait) {
		// The work exists before its memory: a failure between the two would lose the memory for ever.
		SandboxWork<T> work = new SandboxWork<>(this::loadSandbox, sandbox);
		try {
			WorkResult<T> result = startsInTime(work, bytes, wait) ? resultOf(work, timeLimit)
					: new WorkResult.NotStarted<>();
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
			// Work that nobody waits for leaves its thread or the queue. This changes nothing for work with a result.
			work.stop();
			threads.remove(work);
		}
	}

	/** Ends the threads. A caller that waits for its memory, for a thread or for a result does not wait any longer. */
	@Override
	public void close() {
		memory.close();
		threads.shutdownNow().forEach(QuickJsScriptEngine::stop);
	}

	/**
	 * Waits for the memory, and then for a thread. So work that waits for a thread is always work that can start on it.
	 *
	 * @return {@code false} when the budget ended before the start; the work can then still have its memory
	 */
	private boolean startsInTime(SandboxWork<?> work, long bytes, WaitBudget wait) throws InterruptedException {
		// The memory is almost always free, and the first call takes it without a wait.
		if (!work.getsMemory(memory, bytes, 0) && !endsInTime(nanos -> work.getsMemory(memory, bytes, nanos), wait)) {
			return false;
		}
		threads.execute(work);
		return endsInTime(work::startsOrEnds, wait);
	}

	/** Does 1 wait of a caller, and takes its time from the budget. */
	private boolean endsInTime(Wait waiting, WaitBudget wait) throws InterruptedException {
		long start = nanoTime.getAsLong();
		try {
			return waiting.endsIn(wait.remaining().toNanos());
		}
		finally {
			wait.take(Duration.ofNanos(nanoTime.getAsLong() - start));
		}
	}

	private <T> WorkResult<T> resultOf(SandboxWork<T> work, Duration timeLimit) throws InterruptedException {
		try {
			return new WorkResult.Done<>(work.get(timeLimit.toNanos(), TimeUnit.NANOSECONDS));
		}
		catch (TimeoutException _) {
			return new WorkResult.AboveTime<>();
		}
		catch (ExecutionException ex) {
			if (threads.isShutdown()) {
				throw new CancellationException(STOPPED);
			}
			throw failure(ex.getCause());
		}
	}

	/**
	 * The text of the failure and the text of its cause can hold the code or an input, so only their classes go into the
	 * log and to the caller. The class of the cause can be the real reason, because an exception of the sandbox can wrap a
	 * different exception.
	 */
	private static IllegalStateException failure(Throwable failure) {
		Throwable cause = failure.getCause();
		String message = "The script engine failed with an exception of the class " + failure.getClass().getName()
				+ (cause == null ? "." : " and a cause of the class " + cause.getClass().getName() + ".");
		LOG.error(message);
		return new IllegalStateException(message);
	}

	private void loadSandbox() {
		if (!sandboxIsLoaded) {
			QuickJsCompiler.compile(SMALL_CODE, List.of(), MEMORY_OF_A_CHECK_BYTES);
			sandboxIsLoaded = true;
		}
	}

	/** Ends work that gets no thread any more, so that its caller does not wait and its memory comes back. */
	private static void stop(Runnable work) {
		((SandboxWork<?>) work).stop();
	}

	/** 1 wait of a caller: for its memory or for a thread. */
	@FunctionalInterface
	private interface Wait {

		/**
		 * @param nanos the longest wait, in nanoseconds
		 * @return {@code false} when the wait was not successful in this time
		 */
		boolean endsIn(long nanos) throws InterruptedException;

	}

}
