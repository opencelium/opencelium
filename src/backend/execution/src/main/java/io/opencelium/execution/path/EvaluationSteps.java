package io.opencelium.execution.path;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import io.opencelium.execution.path.MemoryBudget.Portion;

/**
 * Runs each evaluation on a thread of the pool in 1 or 2 steps, so that all evaluations at the same time stay in 1
 * memory budget:
 * <ol>
 * <li>An evaluation starts with a small fixed part of the memory. The budget has 1 reserved small part for each thread,
 * so this step waits only for a free thread. Almost all evaluations end here.</li>
 * <li>An evaluation that needs more stops, and it loses what it found. It starts again when the budget has the memory of
 * its full limit. This is safe, because an evaluation changes no data. The caller waits for the memory on its own thread,
 * and it holds no memory and no thread of the pool during that wait. The callers get the memory in their order.</li>
 * </ol>
 * The memory of the second step is never the reserved one, so the evaluations of both steps together never have more
 * than the budget. When the pool has more than 1 thread, 1 of them is always free for the first step. An evaluation that
 * needs little memory then never waits for the ones that need much.
 * <p>
 * A {@link KeptBody} gets its JSON value in the second step of 1 evaluation. The other callers of the body wait for that
 * and hold no memory. They then start with the first step again, which is sufficient for most paths in a parsed body.
 * <p>
 * The memory limit of a run can be more than the budget has for 1 evaluation. The evaluation then gets the memory that the
 * budget has, and it is above its limit when it needs more. When the JVM cannot measure the memory, each evaluation ends
 * in the first step. When the JVM loses the measure during that step, the evaluation starts again too, and the second step
 * gives the answer of an evaluation without a measure.
 */
final class EvaluationSteps implements AutoCloseable {

	/** The memory of the first step, which is sufficient for a path in most bodies of 100 kB. */
	private static final long MAX_SMALL_PART = 2L * 1024 * 1024;

	/** The small parts of all threads together have at most the budget divided by this number. */
	private static final int SMALL_PARTS_DIVISOR = 8;

	/**
	 * The memory of a request in the second step. Its guard counts each path alone. The other 64 MB are for what it does
	 * not count: the parse of the body, which has 1 MB at most, and the texts of the paths before. When a small budget has
	 * less memory for the second step, a request takes all of it, so it is the only evaluation there.
	 */
	private static final long MEMORY_OF_A_REQUEST = EvaluationGuard.MAX_ALLOCATED_BYTES + 64L * 1024 * 1024;

	private final ExecutorService executor;

	private final LongSupplier allocatedBytes;

	private final LongSupplier nanoTime;

	private final MemoryBudget memory;

	private final long smallPart;

	/** The most memory that all evaluations in the second step have together, so also the most that 1 of them can get. */
	private final long largeMemory;

	/**
	 * An evaluation in the second step takes this memory at least, also when its limit is less. As many of these portions
	 * as the pool has threads are more than {@link #largeMemory}, so 1 thread stays free for the first step.
	 */
	private final long minLargePortion;

	/**
	 * @param executor       a fixed number of platform threads: a {@link ThreadPoolExecutor}, or an executor with 1 thread
	 * @param allocatedBytes gives the bytes that the current thread allocated, or -1 when the JVM cannot give them
	 * @param nanoTime       the clock of the time limit of a run, in nanoseconds
	 * @param memory         the memory of all evaluations
	 */
	EvaluationSteps(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime, MemoryBudget memory) {
		this.executor = executor;
		this.allocatedBytes = allocatedBytes;
		this.nanoTime = nanoTime;
		this.memory = memory;
		long threads = executor instanceof ThreadPoolExecutor pool ? pool.getMaximumPoolSize() : 1;
		this.smallPart = Math.min(MAX_SMALL_PART, memory.maxBytes() / SMALL_PARTS_DIVISOR / threads);
		memory.reserve(threads * smallPart);
		this.largeMemory = memory.maxBytes();
		this.minLargePortion = Math.min(largeMemory, largeMemory / threads + 1);
	}

	/**
	 * Runs an evaluation of a run, and waits for its answer without a limit of the wait. The time limit of the run starts
	 * with each step, on the thread of the pool, so no wait counts.
	 *
	 * @param limits     the limits of the run; the memory limit is for all parts of the evaluation together
	 * @param bodies     the kept bodies that the evaluation reads; empty for another evaluation
	 * @param evaluation the evaluation; it gets the guard of the thread that runs it, and the memory of the second step, or
	 *                   {@code null} in the first step. It can run more than 1 time.
	 * @return the answer; never {@code null}
	 * @throws InterruptedException  when the waiting thread is interrupted, also when the evaluation has ended before
	 * @throws ExecutionException    when the evaluation fails; its cause is the failure
	 * @throws CancellationException when {@link #close()} comes before the end of the evaluation
	 */
	<T> T evaluateForRun(PathLimits limits, List<KeptBody> bodies, BiFunction<EvaluationGuard, Portion, T> evaluation)
			throws InterruptedException, ExecutionException {
		long largePart = Math.min(limits.maxPathMemoryBytes(), largeMemory);
		int parsesOfOthers = 0;
		while (true) {
			Optional<KeptBody> toParse = bodies.stream().filter(body -> !body.isParsed()).findFirst();
			Optional<T> answer = evaluateInSmallPart(TimeLimit.none(),
					() -> guardOfRun(limits, Math.min(largePart, smallPart), largePart),
					guard -> evaluation.apply(guard, null));
			if (answer.isPresent()) {
				return answer.get();
			}
			if (toParse.isEmpty()) {
				return evaluateInLargePart(limits, largePart, evaluation);
			}
			KeptBody body = toParse.get();
			body.parsing().lockInterruptibly();
			try {
				// Another caller can parse the body in the meantime. The first step is then sufficient for most paths, but an
				// evaluation that waits for memory can end the JSON value before that step. So this caller tries it again
				// only 1 time for each body.
				if (!body.isParsed() || ++parsesOfOthers > bodies.size()) {
					return evaluateInLargePart(limits, largePart, evaluation);
				}
			}
			finally {
				body.parsing().unlock();
			}
		}
	}

	private <T> T evaluateInLargePart(PathLimits limits, long largePart,
			BiFunction<EvaluationGuard, Portion, T> evaluation) throws InterruptedException, ExecutionException {
		return evaluateInLargePart(TimeLimit.none(), largePart, () -> guardOfRun(limits, largePart, largePart),
				evaluation);
	}

	/**
	 * @param maxBytes  the memory that the thread can allocate
	 * @param largePart the memory limit of the evaluation, which also counts the parse of a kept body by another evaluation
	 */
	private EvaluationGuard guardOfRun(PathLimits limits, long maxBytes, long largePart) {
		return EvaluationGuard.ofAllParts(TimeLimit.after(limits.maxPathTime(), nanoTime), maxBytes, largePart,
				allocatedBytes);
	}

	/**
	 * Runs an evaluation of a request, and waits for its answer until the end of the time limit. Each wait counts. In the
	 * second step, each path can allocate {@value EvaluationGuard#MAX_ALLOCATED_BYTES} bytes, also in an application whose
	 * budget is smaller.
	 *
	 * @param timeLimit  the time limit of the request, for all waits and for both steps
	 * @param evaluation the evaluation; it gets the guard of the thread that runs it. It can run 2 times.
	 * @return the answer; never {@code null}
	 * @throws PathTimeLimitException when the time limit ends before the evaluation ends
	 * @throws InterruptedException   as {@link #evaluateForRun} does
	 * @throws ExecutionException     as {@link #evaluateForRun} does
	 * @throws CancellationException  as {@link #evaluateForRun} does
	 */
	<T> T evaluateForRequest(TimeLimit timeLimit, Function<EvaluationGuard, T> evaluation)
			throws InterruptedException, ExecutionException {
		Optional<T> answer = evaluateInSmallPart(timeLimit,
				() -> EvaluationGuard.ofAllParts(timeLimit, smallPart, allocatedBytes), evaluation);
		return answer.isPresent() ? answer.get()
				: evaluateInLargePart(timeLimit, Math.min(MEMORY_OF_A_REQUEST, largeMemory),
						() -> new EvaluationGuard(timeLimit, allocatedBytes), (guard, _) -> evaluation.apply(guard));
	}

	/**
	 * Does the first step.
	 *
	 * @param wait  the time limit of the wait for a thread
	 * @param guard makes the guard of the evaluation, on its thread
	 * @return the answer; empty when the evaluation needs more than the small part
	 */
	private <T> Optional<T> evaluateInSmallPart(TimeLimit wait, Supplier<EvaluationGuard> guard,
			Function<EvaluationGuard, T> evaluation) throws InterruptedException, ExecutionException {
		return resultOf(new Task<>(() -> answerInSmallPart(guard.get(), evaluation), new AtomicReference<>()), wait);
	}

	/**
	 * Does the second step.
	 *
	 * @param wait      the time limit of the waits for memory and for a thread
	 * @param largePart the memory that the evaluation can use
	 * @param guard     makes the guard of the evaluation, on its thread
	 */
	private <T> T evaluateInLargePart(TimeLimit wait, long largePart, Supplier<EvaluationGuard> guard,
			BiFunction<EvaluationGuard, Portion, T> evaluation) throws InterruptedException, ExecutionException {
		// The task exists before the memory, and then gets it without a new object. An OutOfMemoryError between the two
		// would lose the memory of the budget for ever, because nothing gives back a portion that no task has.
		AtomicReference<Portion> memoryOfTheTask = new AtomicReference<>();
		Task<T> largeStep = new Task<>(() -> evaluation.apply(guard.get(), memoryOfTheTask.get()), memoryOfTheTask);
		Optional<Portion> portion = memory.take(Math.max(largePart, minLargePortion), wait.remainingNanos());
		if (portion.isEmpty()) {
			throw new PathTimeLimitException();
		}
		memoryOfTheTask.set(portion.get());
		return resultOf(largeStep, wait);
	}

	/**
	 * @return the answer; empty when the evaluation needs more than the small part. The guard tells it, and not the answer
	 *         or the exception: they can be the ones of an evaluation that lost a value at the end of its memory.
	 */
	private static <T> Optional<T> answerInSmallPart(EvaluationGuard guard, Function<EvaluationGuard, T> evaluation) {
		try {
			T answer = evaluation.apply(guard);
			return guard.needsMoreMemory() ? Optional.empty() : Optional.of(answer);
		}
		catch (RuntimeException failure) {
			if (guard.needsMoreMemory()) {
				return Optional.empty();
			}
			throw failure;
		}
	}

	/** Ends each wait and stops the threads of the pool; the guard of an evaluation then ends it, and nobody waits for it. */
	@Override
	public void close() {
		memory.close();
		for (Runnable waiting : executor.shutdownNow()) {
			if (waiting instanceof Task<?> task) {
				endWithoutRun(task);
			}
		}
	}

	/** Runs the task on a thread of the pool and waits for its result. */
	private <T> T resultOf(Task<T> task, TimeLimit wait) throws InterruptedException, ExecutionException {
		start(task);
		try {
			return unlessInterrupted(task.get(wait.remainingNanos(), TimeUnit.NANOSECONDS));
		}
		catch (TimeoutException timeEnded) {
			abandon(task);
			throw new PathTimeLimitException();
		}
		catch (InterruptedException interrupted) {
			abandon(task);
			throw interrupted;
		}
	}

	/** Gives the task to the pool. After {@link #close()} no thread takes it, and its caller gets the cancelled task. */
	private void start(Task<?> task) {
		try {
			executor.execute(task);
		}
		catch (RejectedExecutionException closed) {
			endWithoutRun(task);
		}
		catch (RuntimeException | Error failure) {
			// For example, the system has no memory for a new thread of the pool.
			endWithoutRun(task);
			throw failure;
		}
	}

	/**
	 * A task that has ended gives its result also to an interrupted thread: {@link FutureTask#get()} looks at the interrupt
	 * only while it waits. Without this check, a cancelled caller goes on when its evaluation is fast.
	 */
	private static <T> T unlessInterrupted(T result) throws InterruptedException {
		if (Thread.interrupted()) {
			throw new InterruptedException();
		}
		return result;
	}

	/** Takes the task out of the queue, or interrupts it when it runs; its guard then ends the evaluation. */
	private void abandon(Task<?> task) {
		task.cancel(true);
		if (executor instanceof ThreadPoolExecutor pool && pool.remove(task)) {
			endWithoutRun(task);
		}
	}

	/** Ends a task that no thread takes. The memory comes back after the cancel, because the task can do no work then. */
	private static void endWithoutRun(Task<?> task) {
		try {
			task.cancel(false);
		}
		finally {
			task.giveMemoryBack();
		}
	}

	/**
	 * 1 step of an evaluation. A cancelled task can still be on its thread, and it needs its memory until it leaves it. So
	 * the end of the run gives the memory back, and not the end of the wait for the result. A thread also runs a task that
	 * was cancelled in the queue, which then only gives the memory back.
	 */
	private static final class Task<T> extends FutureTask<T> {

		private final AtomicReference<Portion> memory;

		/**
		 * @param memory the memory of the second step, which the caller sets before a thread can see the task. Without a
		 *               portion in the first step: its small part belongs to the thread, and not to the evaluation.
		 */
		Task(Callable<T> step, AtomicReference<Portion> memory) {
			super(step);
			this.memory = memory;
		}

		@Override
		public void run() {
			try {
				super.run();
			}
			finally {
				giveMemoryBack();
			}
		}

		/** A second call has no effect. */
		private void giveMemoryBack() {
			Portion portion = memory.get();
			if (portion != null) {
				portion.close();
			}
		}

	}

}
