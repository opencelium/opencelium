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
import java.util.function.BooleanSupplier;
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

/** No Spring component: a worker and core in the cloud mode scan this package too, but must have no script engine. */
public final class QuickJsScriptEngine implements ScriptEngine, RunScriptEngine, AutoCloseable {

	private static final Log LOG = LogFactory.getLog(QuickJsScriptEngine.class);

	private static final Duration TIME_OF_A_CHECK = Duration.ofSeconds(1);

	private static final int MEMORY_OF_A_CHECK_MB = 32;

	private static final long BYTES_OF_1_MB = 1024L * 1024;

	private static final long MEMORY_OF_A_CHECK_BYTES = MEMORY_OF_A_CHECK_MB * BYTES_OF_1_MB;

	private static final int PART_OF_THE_MEMORY = 8;

	/** Code with many levels needs up to 24 MB. With less, the state of the JVM decides if a code is too deep. */
	private static final long STACK_BYTES = 64L * 1024 * 1024;

	/** A thread without work must end, because its stack keeps the memory of the deepest code. */
	private static final Duration IDLE_TIME = Duration.ofMinutes(1);

	private static final String STOPPED = "The work on a script was stopped before its end.";

	private final ThreadPoolExecutor threads;

	private final LongSupplier nanoTime;

	private final long memoryBytes;

	private final MemoryBudget memory;

	private final Duration timeOfACheck;

	public QuickJsScriptEngine() {
		this(Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory());
	}

	QuickJsScriptEngine(int processors, long maxHeapBytes) {
		this(fixedPool(poolSize(processors, maxHeapBytes)), System::nanoTime,
				Math.max(maxHeapBytes / PART_OF_THE_MEMORY, MEMORY_OF_A_CHECK_BYTES));
	}

	QuickJsScriptEngine(int threads) {
		this(fixedPool(threads), System::nanoTime);
	}

	QuickJsScriptEngine(int threads, Duration timeOfACheck) {
		this(fixedPool(threads), System::nanoTime, threads * MEMORY_OF_A_CHECK_BYTES, timeOfACheck);
	}

	QuickJsScriptEngine(ThreadPoolExecutor threads, LongSupplier nanoTime) {
		this(threads, nanoTime, threads.getMaximumPoolSize() * MEMORY_OF_A_CHECK_BYTES);
	}

	private QuickJsScriptEngine(ThreadPoolExecutor threads, LongSupplier nanoTime, long memoryBytes) {
		this(threads, nanoTime, memoryBytes, TIME_OF_A_CHECK);
	}

	private QuickJsScriptEngine(ThreadPoolExecutor threads, LongSupplier nanoTime, long memoryBytes,
			Duration timeOfACheck) {
		this.threads = threads;
		this.nanoTime = nanoTime;
		this.memoryBytes = memoryBytes;
		this.memory = new MemoryBudget(memoryBytes);
		this.timeOfACheck = timeOfACheck;
	}

	static ThreadPoolExecutor fixedPool(int threads) {
		ThreadFactory factory = Thread.ofPlatform()
			.name("script-", 1)
			.daemon()
			.stackSize(STACK_BYTES)
			// A thread must keep nothing of the request that starts it, for example its OpenCelium user.
			.inheritInheritableThreadLocals(false)
			.factory();
		ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, IDLE_TIME.toSeconds(), TimeUnit.SECONDS,
				new LinkedBlockingQueue<>(), factory, (work, _) -> stop(work));
		pool.allowCoreThreadTimeOut(true);
		return pool;
	}

	static int poolSize(int processors, long maxHeapBytes) {
		return Math.clamp(maxHeapBytes / PART_OF_THE_MEMORY / MEMORY_OF_A_CHECK_BYTES, 1, processors);
	}

	@Override
	public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
		return switch (inASandbox(() -> QuickJsCompiler.compile(code, inputs, MEMORY_OF_A_CHECK_BYTES),
				MEMORY_OF_A_CHECK_BYTES, timeOfACheck, wait)) {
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

	@Override
	public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs,
			BooleanSupplier stopped) {
		if (!(script instanceof QuickJsScript(byte[] bytecode, ScriptLimits limits))) {
			throw new IllegalArgumentException("This script engine did not prepare the script.");
		}
		long scriptBytes = memoryOfAScript(limits);
		return switch (inASandbox(() -> QuickJsRun.of(bytecode, timeZone, inputs, stopped, scriptBytes),
				scriptBytes, limits.maxScriptTime(), WaitBudget.withoutALimit())) {
			case WorkResult.Done(RunResult.Ended(ScriptOutcome outcome)) -> outcome;
			case WorkResult.Done(RunResult.AboveMemory _) -> aboveTheMemory(limits);
			case WorkResult.Done(RunResult.Stopped _) ->
				throw new CancellationException("The workflow run stopped before the start of the script.");
			case WorkResult.AboveTime() -> new ScriptOutcome.AboveLimit(Limit.TIME, limits.maxScriptSeconds());
			case WorkResult.NotStarted() ->
				throw new IllegalStateException("A script that can wait without a limit did not start.");
		};
	}

	/** Names the limit that helps: with little memory in the process, a higher setting changes nothing. */
	private ScriptOutcome aboveTheMemory(ScriptLimits limits) {
		return limits.maxScriptMemoryBytes() <= memoryBytes
				? new ScriptOutcome.AboveLimit(Limit.MEMORY, limits.maxScriptMemoryMb())
				: new ScriptOutcome.AboveLimit(Limit.PROCESS_MEMORY, Math.toIntExact(memoryBytes / BYTES_OF_1_MB));
	}

	private long memoryOfAScript(ScriptLimits limits) {
		return Math.min(limits.maxScriptMemoryBytes(), memoryBytes);
	}

	private <T> WorkResult<T> inASandbox(Callable<T> sandbox, long bytes, Duration timeLimit, WaitBudget wait) {
		// The work exists before its memory: a failure between the two would lose the memory for ever.
		SandboxWork<T> work = new SandboxWork<>(LocalDateModule::bytecode, sandbox);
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
			// Work that nobody waits for must leave its thread or the queue.
			work.stop();
			threads.remove(work);
		}
	}

	@Override
	public void close() {
		memory.close();
		threads.shutdownNow().forEach(QuickJsScriptEngine::stop);
	}

	/** The memory comes before the thread, so that work in the queue can always start on a free thread. */
	private boolean startsInTime(SandboxWork<?> work, long bytes, WaitBudget wait) throws InterruptedException {
		if (!work.getsMemory(memory, bytes, 0) && !endsInTime(nanos -> work.getsMemory(memory, bytes, nanos), wait)) {
			return false;
		}
		threads.execute(work);
		return endsInTime(work::startsOrEnds, wait);
	}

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

	private static IllegalStateException failure(Throwable failure) {
		Throwable cause = failure.getCause();
		// No text of the failure or of its cause, because it can hold the code or an input. The class of the cause can
		// be the real reason.
		String message = "The script engine failed with an exception of the class " + failure.getClass().getName()
				+ (cause == null ? "." : " and a cause of the class " + cause.getClass().getName() + ".");
		LOG.error(message);
		return new IllegalStateException(message);
	}

	/** Without it, the caller of work without a thread waits for ever, and the memory does not come back. */
	private static void stop(Runnable work) {
		((SandboxWork<?>) work).stop();
	}

	@FunctionalInterface
	private interface Wait {

		boolean endsIn(long nanos) throws InterruptedException;

	}

}
