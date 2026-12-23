package io.opencelium.execution.path;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;

/**
 * Evaluates the paths of the error conditions of 1 response, and the value paths that a caller reads from it, on a
 * fixed pool of platform threads, and the caller waits for the result. The pool does 2 things:
 * <ul>
 * <li>It bounds the number of evaluations at the same time. An evaluation can use much memory and time, and the caller
 * can be 1 of very many virtual threads. The pool has 1 thread for each processor, and at most as many threads as the
 * heap can hold in evaluations at the same time, which are the half of the heap in memory limits of an evaluation (see
 * {@link #poolSize(int, long)}).</li>
 * <li>It makes the memory limit work. The JVM measures the memory that a thread allocated only for a platform thread,
 * and not for a virtual thread, so the evaluation must not run on the thread of the caller.</li>
 * </ul>
 * The caller waits for the result until the end of its time limit, and the wait in the queue counts. When the time
 * ends, the caller gets {@link PathTimeLimitException}, and its task leaves the queue or, if it runs, the guard in the
 * thread of the task sees the same time limit and stops the work. When the waiting thread is interrupted, it keeps the
 * interrupt flag set and gets {@link PathTimeLimitException} too: its evaluation does not end. A task that fails with
 * an exception other than {@link PathTimeLimitException} gives an {@link IllegalStateException} with the name of the
 * class of the failure and no cause, so that no part of the response is in it. An {@link Error} goes to the caller as
 * it is.
 * <p>
 * The pool is a collaborator that the constructor gives, so that a test controls the threads and the measure of the
 * memory. The closing of the bean stops the threads: a bean that implements {@link AutoCloseable} is closed by the
 * container.
 */
@Component(EvaluationThreads.BEAN_NAME)
public final class EvaluationThreads implements AutoCloseable {

	/** The name of the bean, in the form of the name of {@code RequestBuilder}. */
	static final String BEAN_NAME = "executionEvaluationThreads";

	private final ExecutorService executor;

	private final LongSupplier allocatedBytes;

	/**
	 * The pool of the application: daemon platform threads {@code path-evaluation-N}, as many as {@link #poolSize}
	 * gives for the processors and the heap of this JVM, and the memory measure of this JVM.
	 */
	@Autowired
	public EvaluationThreads() {
		this(fixedPool(poolSize(Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory())),
				memoryOfCurrentThread());
	}

	/**
	 * @param executor       runs the evaluations on platform threads: the memory measure works only there
	 * @param allocatedBytes gives the bytes that the current thread allocated, or -1 when the JVM cannot give them; the
	 *                       guard of an evaluation calls it on the thread of the executor
	 */
	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes) {
		this.executor = executor;
		this.allocatedBytes = allocatedBytes;
	}

	/**
	 * @param executor       runs the evaluations on platform threads: the memory measure works only there
	 * @param allocatedBytes gives the bytes that the current thread allocated, or -1 when the JVM cannot give them; the
	 *                       guard of an evaluation calls it on the thread of the executor
	 * @param nanoTime       the clock of the time limit of {@link #value}, which gives nanoseconds as
	 *                       {@link System#nanoTime()} does
	 */
	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime) {
		throw new UnsupportedOperationException();
	}

	/**
	 * The number of threads: the processors, and at most the heap divided by 2 memory limits of an evaluation, so that
	 * the evaluations at the same time can allocate the half of the heap at most. At least 1.
	 *
	 * @param processors   the number of processors of the JVM
	 * @param maxHeapBytes the largest size of the heap of the JVM, in bytes
	 */
	static int poolSize(int processors, long maxHeapBytes) {
		return (int) Math.max(1, Math.min(processors, maxHeapBytes / (2 * EvaluationGuard.MAX_ALLOCATED_BYTES)));
	}

	/**
	 * Evaluates the error conditions of the response that applies to the status code, on a thread of the pool, and
	 * waits for the result until the deadline. The wait for a free thread counts. A response without an error condition
	 * gets {@code false} at once, with no thread. See {@link ResponsePath} for the rules of the evaluation.
	 *
	 * @param responses     the responses of the operation, each with its error conditions
	 * @param response      the received response
	 * @param deadlineNanos the end of the time limit as a value of {@link System#nanoTime()}, compared by the
	 *                      difference
	 * @return {@code true} when at least 1 error condition of the response of the operation that applies to the status
	 *         code applies; {@code false} when no response of the operation applies
	 * @throws PathTimeLimitException when the time limit ends before the evaluation ends, also when it has ended before
	 *                                it and an error condition is to be evaluated, or when the waiting thread is
	 *                                interrupted, which keeps its interrupt flag set; the exception holds no part of
	 *                                the response
	 */
	public boolean errorConditionApplies(List<Response> responses, ReceivedResponse response, long deadlineNanos) {
		List<ErrorCondition> conditions = ResponsePath.conditionsOf(responses, response.statusCode());
		if (conditions.isEmpty()) {
			return false;
		}
		return run(TimeLimit.until(deadlineNanos),
				guard -> ResponsePath.anyApplies(conditions, response, guard));
	}

	/**
	 * Reads the text of each value path on a thread of the pool, and waits for the result until the deadline. The wait
	 * for a free thread counts. A list without a path gets an empty result at once, with no thread. See
	 * {@link ResponsePath#valueTexts} for the rules of the read.
	 *
	 * @param paths         the value paths, for example the paths of the step references of an authentication step
	 * @param response      the received response
	 * @param deadlineNanos the end of the time limit as a value of {@link System#nanoTime()}, compared by the
	 *                      difference
	 * @return the text of each path; empty when at least 1 path finds no text, number, {@code true} or {@code false}
	 * @throws PathTimeLimitException when the time limit ends before the evaluation ends, also when it has ended before
	 *                                it and a path is to be read, or when the waiting thread is interrupted, which keeps
	 *                                its interrupt flag set; the exception holds no part of the response
	 */
	public Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, ReceivedResponse response,
			long deadlineNanos) {
		return valueTexts(paths, List.of(), response, deadlineNanos);
	}

	/**
	 * Reads the texts of the value paths as {@link #valueTexts(List, ReceivedResponse, long)} does, with the same
	 * thread and the same wait, and also the text of each optional path that finds a value. An optional path that finds
	 * no text, number, {@code true} or {@code false} has no text in the result and fails nothing.
	 *
	 * @param paths         the value paths that must find a value
	 * @param optionalPaths the value paths whose text the caller uses when they find one
	 * @param response      the received response
	 * @param deadlineNanos the end of the time limit as a value of {@link System#nanoTime()}, compared by the
	 *                      difference
	 * @return the text of each path of the first list and of each optional path that finds a value; empty when at least
	 *         1 path of the first list finds no value
	 * @throws PathTimeLimitException as {@link #valueTexts(List, ReceivedResponse, long)} does
	 */
	public Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, List<InvokerPath> optionalPaths,
			ReceivedResponse response, long deadlineNanos) {
		if (paths.isEmpty() && optionalPaths.isEmpty()) {
			return Optional.of(Map.of());
		}
		return run(TimeLimit.until(deadlineNanos),
				guard -> ResponsePath.valueTexts(paths, optionalPaths, response, guard));
	}

	/**
	 * Gives the JSON value that a path finds in a response, in the limits of a run, and waits for it. A path of the
	 * headers follows the header rules of the invoker format: the names are not case-sensitive, the values of 1 header
	 * are 1 text with {@code ", "} between them, and {@code header.$.cookies} gives the cookies. A path of the body reads
	 * a body with a JSON media type and correct JSON, and each other body is a text, which only the path {@code $} gives.
	 * <p>
	 * The time limit starts when a thread of the pool starts the evaluation. The wait for a free thread does not count.
	 *
	 * @param path     the path
	 * @param response the received response
	 * @param limits   the limits of the run
	 * @return the value, or the reason why the path gives none; no kind and no exception shows a part of the response
	 * @throws java.util.concurrent.CancellationException when the waiting thread is interrupted, for example because its
	 *                                                    node is cancelled. The thread keeps its interrupt flag, and the
	 *                                                    exception has no cause.
	 */
	public PathValue value(InvokerPath path, ReceivedResponse response, PathLimits limits) {
		throw new UnsupportedOperationException();
	}

	/** Stops the threads of the pool, also those that evaluate; the guard of an evaluation does not wait for them. */
	@Override
	public void close() {
		executor.shutdownNow();
	}

	/**
	 * Runs the evaluation on a thread of the pool and waits for its result.
	 *
	 * @param timeLimit  the time limit of the caller, which the evaluation also reads
	 * @param evaluation the evaluation; it gets the guard of the thread that runs it
	 */
	private <T> T run(TimeLimit timeLimit, Function<EvaluationGuard, T> evaluation) {
		if (timeLimit.hasEnded()) {
			throw new PathTimeLimitException();
		}
		FutureTask<T> task = new FutureTask<>(() -> evaluation.apply(new EvaluationGuard(timeLimit, allocatedBytes)));
		executor.execute(task);
		try {
			return task.get(timeLimit.remainingNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException timeEnded) {
			abandon(task);
			throw new PathTimeLimitException();
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			abandon(task);
			throw new PathTimeLimitException();
		}
		catch (ExecutionException failure) {
			throw failureOf(failure.getCause());
		}
	}

	/** Takes the task out of the queue, or interrupts it when it runs; its guard ends the run at the time limit. */
	private void abandon(FutureTask<?> task) {
		task.cancel(true);
		if (executor instanceof ThreadPoolExecutor pool) {
			pool.remove(task);
		}
	}

	private static RuntimeException failureOf(Throwable cause) {
		if (cause instanceof PathTimeLimitException timeLimitEnded) {
			return timeLimitEnded;
		}
		if (cause instanceof Error error) {
			throw error;
		}
		// No cause: the text of the exception can hold a part of the response.
		return new IllegalStateException(
				"The evaluation of a path failed with an exception of the class "
						+ cause.getClass().getName() + ".");
	}

	private static ExecutorService fixedPool(int threads) {
		AtomicInteger counter = new AtomicInteger();
		ThreadFactory factory = task -> {
			Thread thread = new Thread(task, "path-evaluation-" + counter.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		};
		return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
				factory);
	}

	/**
	 * The measure of the memory of the current thread of this JVM, for the guard of an evaluation.
	 *
	 * @return a supplier of the bytes that the current thread allocated; a supplier that gives -1 when the JVM does not
	 *         support or has not enabled this measure, or has no bean for it, for example without the module
	 *         {@code jdk.management}. The JVM gives the bytes for a platform thread only: for a virtual thread the
	 *         supplier gives -1.
	 */
	static LongSupplier memoryOfCurrentThread() {
		try {
			if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
					&& bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
				return bean::getCurrentThreadAllocatedBytes;
			}
		}
		catch (LinkageError | RuntimeException unavailable) {
			// The JVM has no such bean: the measure is not there, and the guard gives no result.
		}
		return () -> -1;
	}

}
