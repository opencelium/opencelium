package io.opencelium.execution.path;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.MemoryBudget.Portion;

/** The caller can be a virtual thread, and the JVM measures the memory of a platform thread only. */
@Component(EvaluationThreads.BEAN_NAME)
public final class EvaluationThreads implements AutoCloseable {

	static final String BEAN_NAME = "executionEvaluationThreads";

	private static final String STOPPED = "The evaluation of a path was stopped before its end.";

	private final EvaluationSteps steps;

	private final MemoryBudget memory;

	@Autowired
	public EvaluationThreads() {
		this(fixedPool(poolSize(Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory())),
				memoryOfCurrentThread());
	}

	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes) {
		this(executor, allocatedBytes, System::nanoTime);
	}

	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime) {
		this(executor, allocatedBytes, nanoTime, new MemoryBudget(Runtime.getRuntime().maxMemory() / 2));
	}

	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime,
			MemoryBudget memory) {
		this.memory = memory;
		this.steps = new EvaluationSteps(executor, allocatedBytes, nanoTime, memory);
	}

	/** With a budget below the limit of a request, 1 evaluation can use more than the budget, so it must be alone. */
	static int poolSize(int processors, long maxHeapBytes) {
		return maxHeapBytes / 2 < EvaluationGuard.MAX_ALLOCATED_BYTES ? 1 : processors;
	}

	public boolean errorConditionApplies(List<Response> responses, ReceivedResponse response, long deadlineNanos) {
		List<ErrorCondition> conditions = ResponsePath.conditionsOf(responses, response.statusCode());
		if (conditions.isEmpty()) {
			return false;
		}
		return run(TimeLimit.until(deadlineNanos),
				guard -> ResponsePath.anyApplies(conditions, response, guard));
	}

	public Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, ReceivedResponse response,
			long deadlineNanos) {
		return valueTexts(paths, List.of(), response, ResponsePath.MAX_VALUE_CHARACTERS, deadlineNanos);
	}

	public Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, List<InvokerPath> optionalPaths,
			ReceivedResponse response, long maxCharacters, long deadlineNanos) {
		if (paths.isEmpty() && optionalPaths.isEmpty()) {
			return Optional.of(Map.of());
		}
		return run(TimeLimit.until(deadlineNanos),
				guard -> ResponsePath.valueTexts(paths, optionalPaths, response, maxCharacters, guard));
	}

	public PathValue value(InvokerPath path, ReceivedResponse response, PathLimits limits) {
		return evaluate(limits, reader -> reader.value(path, response));
	}

	public PathValue valueInText(String text, InvokerPath path, PathLimits limits) {
		return evaluate(limits, reader -> reader.valueInText(text, path));
	}

	public PathValue jsonText(InvokerPath path, ReceivedResponse response, PathLimits limits) {
		return evaluate(limits, reader -> reader.jsonText(path, response));
	}

	public KeptBody keep(ReceivedResponse response) {
		return new KeptBody(reader -> reader.bodyOf(response), memory.sharedValue());
	}

	public KeptBody keep(PathValue.JsonText json) {
		return new KeptBody(reader -> reader.valueOf(json), memory.sharedValue());
	}

	public PathValue jsonText(InvokerPath path, KeptBody body, PathLimits limits) {
		return evaluate(limits, List.of(body), (reader, memory) -> reader.jsonText(path, body, memory));
	}

	/** The path must name a list, at a {@code [*]}, a filter or a slice. */
	public ElementTexts elementTexts(InvokerPath path, KeptBody body, PathLimits limits) {
		return evaluate(limits, List.of(body), (reader, memory) -> reader.elementTexts(path, body, memory));
	}

	/** For a path of the headers, {@code json} must be an object with a text for each header. */
	public PathValue jsonTextIn(Object json, InvokerPath path, PathLimits limits) {
		return evaluate(limits, reader -> reader.jsonTextIn(json, path));
	}

	public PathValue jsonText(Object value, PathLimits limits) {
		return evaluate(limits, reader -> reader.jsonText(value));
	}

	public PathValue bodyText(KeptBody body, PathLimits limits) {
		return evaluate(limits, List.of(body), (reader, memory) -> reader.bodyText(body, memory));
	}

	public List<PathValue> values(InvokerPath path, List<PathValue.JsonText> texts, PathLimits limits) {
		if (texts.isEmpty()) {
			return List.of();
		}
		if (path.namesTheFullDocument()
				&& texts.stream().mapToLong(json -> json.text().length()).sum() <= EvaluationGuard.LONG_TEXT) {
			// On the calling thread: most values are small, and they need not wait for the evaluations of others.
			return texts.stream()
				.<PathValue>map(json -> new PathValue.Found(RunJson.valueOf(json.text())))
				.toList();
		}
		return evaluate(limits, reader -> reader.values(path, texts));
	}

	/**
	 * 1 type for each path, in the same order, and empty above a limit. The types and not the values, so that no part of
	 * a large body needs memory after its evaluation.
	 */
	public Optional<List<JsonType>> types(List<InvokerPath> paths, ReceivedResponse response, PathLimits limits) {
		return evaluate(limits, reader -> reader.types(paths, response));
	}

	public ConditionsResult conditions(List<Response> responses, ReceivedResponse response, PathLimits limits) {
		if (ResponsePath.conditionsOf(responses, response.statusCode()).isEmpty()) {
			return new ConditionsResult.DoesNotApply();
		}
		return evaluate(limits, reader -> reader.conditions(responses, response));
	}

	public PageReading page(List<Response> responses, PagePaths paths, ReceivedResponse page, boolean withTheOtherParts,
			PathLimits limits) {
		return evaluate(limits, reader -> reader.page(responses, paths, page, withTheOtherParts));
	}

	public List<PathValue> valuesIn(InvokerPath path, List<KeptBody> texts, PathLimits limits) {
		return evaluate(limits, texts, (reader, memory) -> reader.valuesIn(path, texts, memory));
	}

	private <T> T evaluate(PathLimits limits, Function<PathValueReader, T> evaluation) {
		return evaluate(limits, List.of(), (reader, _) -> evaluation.apply(reader));
	}

	private <T> T evaluate(PathLimits limits, List<KeptBody> bodies,
			BiFunction<PathValueReader, Portion, T> evaluation) {
		try {
			return steps.evaluateForRun(limits, bodies, (guard, memory) -> resultUnlessStopped(
					evaluation.apply(new PathValueReader(limits.maxResponseBytes(), guard), memory)));
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new CancellationException(STOPPED);
		}
		catch (ExecutionException failure) {
			throw failureOf(failure.getCause());
		}
	}

	private static <T> T resultUnlessStopped(T result) {
		if (Thread.currentThread().isInterrupted()) {
			// The guard can have ended the evaluation at the interrupt, so its result can be a wrong limit of the run.
			throw new CancellationException(STOPPED);
		}
		return result;
	}

	@Override
	public void close() {
		steps.close();
	}

	private <T> T run(TimeLimit timeLimit, Function<EvaluationGuard, T> evaluation) {
		if (timeLimit.hasEnded()) {
			throw new PathTimeLimitException();
		}
		try {
			return steps.evaluateForRequest(timeLimit, evaluation);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new PathTimeLimitException();
		}
		catch (CancellationException closed) {
			throw new PathTimeLimitException();
		}
		catch (ExecutionException failure) {
			throw failureOf(failure.getCause());
		}
	}

	private static RuntimeException failureOf(Throwable cause) {
		if (cause instanceof PathTimeLimitException timeLimitEnded) {
			return timeLimitEnded;
		}
		if (cause instanceof CancellationException stopped) {
			return stopped;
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

	/** Gives -1 on a virtual thread, and when the JVM has no measure, for example without {@code jdk.management}. */
	static LongSupplier memoryOfCurrentThread() {
		try {
			if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
					&& bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
				return bean::getCurrentThreadAllocatedBytes;
			}
		}
		catch (LinkageError | RuntimeException unavailable) {
		}
		return () -> -1;
	}

}
