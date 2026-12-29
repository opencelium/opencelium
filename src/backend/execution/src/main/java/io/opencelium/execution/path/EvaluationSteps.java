package io.opencelium.execution.path;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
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
 * An evaluation that needs more than its small part runs again with its full limit, so it must change no data that
 * stays. While its caller waits for that memory, it holds no memory and no thread of the pool: the first step of
 * another evaluation never waits for it.
 */
final class EvaluationSteps implements AutoCloseable {

	/** Sufficient for a path in most bodies of 100 kB. */
	private static final long MAX_SMALL_PART = 2L * 1024 * 1024;

	private static final int SMALL_PARTS_DIVISOR = 8;

	/**
	 * The guard of a request counts each path alone. The other 64 MB are for what it does not count: the parse of a
	 * body of 1 MB or less, and the texts of the paths before.
	 */
	private static final long MEMORY_OF_A_REQUEST = EvaluationGuard.MAX_ALLOCATED_BYTES + 64L * 1024 * 1024;

	private final ExecutorService executor;

	private final LongSupplier allocatedBytes;

	private final LongSupplier nanoTime;

	private final MemoryBudget memory;

	private final long smallPart;

	private final long largeMemory;

	/** Large enough that 1 thread of a pool with 2 or more always stays free for the first step. */
	private final long minLargePortion;

	EvaluationSteps(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime, MemoryBudget memory) {
		this.executor = executor;
		this.allocatedBytes = allocatedBytes;
		this.nanoTime = nanoTime;
		this.memory = memory;
		// Another executor must have 1 thread.
		long threads = executor instanceof ThreadPoolExecutor pool ? pool.getMaximumPoolSize() : 1;
		this.smallPart = Math.min(MAX_SMALL_PART, memory.maxBytes() / SMALL_PARTS_DIVISOR / threads);
		memory.reserve(threads * smallPart);
		this.largeMemory = memory.maxBytes();
		this.minLargePortion = Math.min(largeMemory, largeMemory / threads + 1);
	}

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
				// Another caller can have parsed the body in the meantime, and the first step is then sufficient for
				// most paths. An evaluation that waits for memory can end the JSON value before that step, so this
				// caller tries it again only 1 time for each body.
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

	private EvaluationGuard guardOfRun(PathLimits limits, long maxBytes, long largePart) {
		// On the thread of the pool, so the wait for a thread or for memory does not count.
		return EvaluationGuard.ofAllParts(TimeLimit.after(limits.maxPathTime(), nanoTime), maxBytes, largePart,
				allocatedBytes);
	}

	<T> T evaluateForRequest(TimeLimit timeLimit, Function<EvaluationGuard, T> evaluation)
			throws InterruptedException, ExecutionException {
		Optional<T> answer = evaluateInSmallPart(timeLimit,
				() -> EvaluationGuard.ofAllParts(timeLimit, smallPart, allocatedBytes), evaluation);
		return answer.isPresent() ? answer.get()
				: evaluateInLargePart(timeLimit, Math.min(MEMORY_OF_A_REQUEST, largeMemory),
						() -> new EvaluationGuard(timeLimit, allocatedBytes), (guard, _) -> evaluation.apply(guard));
	}

	private <T> Optional<T> evaluateInSmallPart(TimeLimit wait, Supplier<EvaluationGuard> guard,
			Function<EvaluationGuard, T> evaluation) throws InterruptedException, ExecutionException {
		return resultOf(new Task<>(() -> answerInSmallPart(guard.get(), evaluation), new AtomicReference<>()), wait);
	}

	private <T> T evaluateInLargePart(TimeLimit wait, long largePart, Supplier<EvaluationGuard> guard,
			BiFunction<EvaluationGuard, Portion, T> evaluation) throws InterruptedException, ExecutionException {
		// The task exists before the memory, and then gets it without a new object. An OutOfMemoryError between the two
		// would lose the memory of the budget for ever.
		AtomicReference<Portion> memoryOfTheTask = new AtomicReference<>();
		Task<T> largeStep = new Task<>(() -> evaluation.apply(guard.get(), memoryOfTheTask.get()), memoryOfTheTask);
		Optional<Portion> portion = memory.take(Math.max(largePart, minLargePortion), wait.remainingNanos());
		if (portion.isEmpty()) {
			throw new PathTimeLimitException();
		}
		memoryOfTheTask.set(portion.get());
		return resultOf(largeStep, wait);
	}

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

	@Override
	public void close() {
		memory.close();
		for (Runnable waiting : executor.shutdownNow()) {
			if (waiting instanceof Task<?> task) {
				endWithoutRun(task);
			}
		}
	}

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

	private void start(Task<?> task) {
		try {
			executor.execute(task);
		}
		catch (RejectedExecutionException closed) {
			endWithoutRun(task);
		}
		catch (RuntimeException | Error failure) {
			endWithoutRun(task);
			throw failure;
		}
	}

	/** {@link FutureTask#get()} looks at the interrupt only while it waits, and a fast evaluation needs no wait. */
	private static <T> T unlessInterrupted(T result) throws InterruptedException {
		if (Thread.interrupted()) {
			throw new InterruptedException();
		}
		return result;
	}

	private void abandon(Task<?> task) {
		task.cancel(true);
		if (executor instanceof ThreadPoolExecutor pool && pool.remove(task)) {
			endWithoutRun(task);
		}
	}

	/** The memory comes back after the cancel, because the task can do no work then. */
	private static void endWithoutRun(Task<?> task) {
		try {
			task.cancel(false);
		}
		finally {
			task.giveMemoryBack();
		}
	}

	/** A cancelled task needs its memory until it leaves its thread, so the end of the run gives the memory back. */
	private static final class Task<T> extends FutureTask<T> {

		private final AtomicReference<Portion> memory;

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

		private void giveMemoryBack() {
			Portion portion = memory.get();
			if (portion != null) {
				portion.close();
			}
		}

	}

}
