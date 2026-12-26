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

/**
 * Evaluates the paths that a caller reads from 1 response on a fixed pool of platform threads, and the caller waits for
 * the result. The request operations are {@link #errorConditionApplies} for the paths of the error conditions, and
 * {@link #valueTexts} for the value paths. The run operations are {@link #value} for the JSON value of a path, and
 * {@link #valueInText} for the same in a value that is a text and that the run does not keep. For the values that a run
 * keeps, they are {@link #jsonText(InvokerPath, ReceivedResponse, PathLimits)} for the JSON text of the value of a path,
 * {@link #jsonTextIn} for the same in a JSON value that is no response, {@link #jsonText(Object, PathLimits)} for the
 * JSON text of a value, {@link #bodyText} for the one of a full body, and {@link #values} for the values that a path finds
 * in such texts. When many paths read 1 large body or 1 large text, {@link #keep} gives a {@link KeptBody}, which all of
 * them read with 1 parse. {@link #conditions} evaluates the error conditions for a response of a run, and {@link #page}
 * does it for a page of a list together with the paths of the pagination.
 * <p>
 * An evaluation can use much time and memory, and the caller can be 1 of very many virtual threads. So the evaluations
 * have 1 thread for each processor, and all of them share 1 {@link MemoryBudget}, the half of the heap.
 * {@link EvaluationSteps} gives them the memory: when there is more than 1 thread, an evaluation that needs little memory
 * never waits for the ones that need much. The caller does not evaluate itself, because the JVM measures the memory that
 * a thread allocated only for a platform thread, and not for a virtual thread.
 * <p>
 * The caller of a request operation gives a deadline. It waits for the result until then, and each wait for a thread or
 * for memory counts. When the time ends, the caller gets {@link PathTimeLimitException}, and its task leaves the queue
 * or, if it runs, the guard in the thread of the task sees the same time limit and stops the work. When the caller is
 * interrupted, it keeps the interrupt flag set and gets {@link PathTimeLimitException} too, also when its evaluation
 * already has a result. It gets the same exception when {@link #close()} ends its wait or comes before it.
 * <p>
 * The caller of a run operation gives the limits of its run. It waits without a deadline, because the time limit starts
 * with the evaluation, and the guard ends the evaluation at that limit. An interrupt of the caller gives a
 * {@link CancellationException}, also when the evaluation already has a result. A task that has not ended leaves the
 * queue or stops.
 * <p>
 * For each operation, a task that fails with another exception gives an {@link IllegalStateException} with the name of
 * the class of the failure and no cause, so that no part of the response is in it. An {@link Error} goes to the caller
 * as it is.
 * <p>
 * The pool, the measure of the memory, the clock and the budget are collaborators that a constructor gets, so that a test
 * controls them. The closing of the bean stops the threads: a bean that implements {@link AutoCloseable} is closed by the
 * container.
 */
@Component(EvaluationThreads.BEAN_NAME)
public final class EvaluationThreads implements AutoCloseable {

	/** The name of the bean, in the form of the name of {@code RequestBuilder}. */
	static final String BEAN_NAME = "executionEvaluationThreads";

	private static final String STOPPED = "The evaluation of a path was stopped before its end.";

	private final EvaluationSteps steps;

	private final MemoryBudget memory;

	/**
	 * The evaluations of the application: daemon platform threads {@code path-evaluation-N}, as many as {@link #poolSize}
	 * gives for the processors and the heap of this JVM, the memory measure of this JVM, and the half of its heap as the
	 * memory of all evaluations.
	 */
	@Autowired
	public EvaluationThreads() {
		this(fixedPool(poolSize(Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory())),
				memoryOfCurrentThread());
	}

	/**
	 * Evaluations with the clock of the JVM, and with the half of the heap of this JVM as the memory of all evaluations.
	 *
	 * @param executor       as in {@link #EvaluationThreads(ExecutorService, LongSupplier, LongSupplier, MemoryBudget)}
	 * @param allocatedBytes as in {@link #EvaluationThreads(ExecutorService, LongSupplier, LongSupplier, MemoryBudget)}
	 */
	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes) {
		this(executor, allocatedBytes, System::nanoTime);
	}

	/**
	 * Evaluations with the half of the heap of this JVM as the memory of all evaluations.
	 *
	 * @param executor       as in {@link #EvaluationThreads(ExecutorService, LongSupplier, LongSupplier, MemoryBudget)}
	 * @param allocatedBytes as in {@link #EvaluationThreads(ExecutorService, LongSupplier, LongSupplier, MemoryBudget)}
	 * @param nanoTime       as in {@link #EvaluationThreads(ExecutorService, LongSupplier, LongSupplier, MemoryBudget)}
	 */
	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime) {
		this(executor, allocatedBytes, nanoTime, new MemoryBudget(Runtime.getRuntime().maxMemory() / 2));
	}

	/**
	 * @param executor       the threads of all evaluations, which are platform threads: the memory measure works only
	 *                       there. Their number is fixed: a {@link ThreadPoolExecutor}, or an executor with 1 thread. An
	 *                       evaluation that needs little memory always finds a thread, so the evaluations that need much
	 *                       memory never have all threads, when there is more than 1.
	 * @param allocatedBytes gives the bytes that the current thread allocated, or -1 when the JVM cannot give them; the
	 *                       guard of an evaluation calls it on the thread of the executor
	 * @param nanoTime       the clock of the time limit of a run operation, which gives nanoseconds as
	 *                       {@link System#nanoTime()} does
	 * @param memory         the memory of all evaluations at the same time. An evaluation starts with a small fixed part.
	 *                       When it needs more, it stops, and it starts again when the budget has the memory of its full
	 *                       limit. A limit can be above the memory that the budget has for 1 evaluation: it then starts
	 *                       again with that memory. {@link #close()} closes the budget too, for all its users.
	 */
	public EvaluationThreads(ExecutorService executor, LongSupplier allocatedBytes, LongSupplier nanoTime,
			MemoryBudget memory) {
		this.memory = memory;
		this.steps = new EvaluationSteps(executor, allocatedBytes, nanoTime, memory);
	}

	/**
	 * The number of threads: 1 for each processor. The memory budget limits the memory of the evaluations, so the number
	 * of threads does not. But a heap whose half is less than the memory limit of an evaluation of a request operation has
	 * 1 thread: such an evaluation can use more than the budget there, so it is the only one.
	 *
	 * @param processors   the number of processors of the JVM
	 * @param maxHeapBytes the largest size of the heap of the JVM, in bytes
	 */
	static int poolSize(int processors, long maxHeapBytes) {
		return maxHeapBytes / 2 < EvaluationGuard.MAX_ALLOCATED_BYTES ? 1 : processors;
	}

	/**
	 * Evaluates the error conditions of the response that applies to the status code, on a thread of the pool, and
	 * waits for the result until the deadline. The wait for a free thread and for memory counts. A response without an
	 * error condition gets {@code false} at once, with no thread. See {@link ResponsePath} for the rules of the evaluation.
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
	 * for a free thread and for memory counts. A list without a path gets an empty result at once, with no thread. See
	 * {@link ResponsePath#valueTexts} for the rules of the read.
	 *
	 * @param paths         the value paths, for example the paths of the step references of an authentication step
	 * @param response      the received response
	 * @param deadlineNanos the end of the time limit as a value of {@link System#nanoTime()}, compared by the
	 *                      difference
	 * @return the text of each path; empty when at least 1 path finds no text, number, {@code true} or {@code false},
	 *         and when the texts have more than {@value ResponsePath#MAX_VALUE_CHARACTERS} characters together
	 * @throws PathTimeLimitException when the time limit ends before the evaluation ends, also when it has ended before
	 *                                it and a path is to be read, or when the waiting thread is interrupted, which keeps
	 *                                its interrupt flag set; the exception holds no part of the response
	 */
	public Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, ReceivedResponse response,
			long deadlineNanos) {
		return valueTexts(paths, List.of(), response, ResponsePath.MAX_VALUE_CHARACTERS, deadlineNanos);
	}

	/**
	 * Reads the texts of the value paths as {@link #valueTexts(List, ReceivedResponse, long)} does, with the same
	 * thread and the same wait, and also the text of each optional path that finds a value. An optional path that finds
	 * no text, number, {@code true} or {@code false}, or whose text is above the limit of the characters, has no text in
	 * the result and fails nothing.
	 *
	 * @param paths         the value paths that must find a value
	 * @param optionalPaths the value paths whose text the caller uses when they find one
	 * @param response      the received response
	 * @param maxCharacters the most characters that the texts have together
	 * @param deadlineNanos the end of the time limit as a value of {@link System#nanoTime()}, compared by the
	 *                      difference
	 * @return the text of each path of the first list and of each optional path that finds a value; empty when at least
	 *         1 path of the first list finds no value, and when the texts of the first list are above the limit
	 * @throws PathTimeLimitException as {@link #valueTexts(List, ReceivedResponse, long)} does
	 */
	public Optional<Map<InvokerPath, String>> valueTexts(List<InvokerPath> paths, List<InvokerPath> optionalPaths,
			ReceivedResponse response, long maxCharacters, long deadlineNanos) {
		if (paths.isEmpty() && optionalPaths.isEmpty()) {
			return Optional.of(Map.of());
		}
		return run(TimeLimit.until(deadlineNanos),
				guard -> ResponsePath.valueTexts(paths, optionalPaths, response, maxCharacters, guard));
	}

	/**
	 * Gives the JSON value that a path finds in a response, in the limits of a run, and waits for it. A path of the
	 * headers follows the header rules of the invoker format: the names are not case-sensitive, the values of 1 header
	 * are 1 text with {@code ", "} between them, {@code header.$.cookies} gives the cookies, and {@code header.$.link.next}
	 * gives the URL of the link with the relation type {@code next}. A path of the body reads a body with a JSON media type
	 * and correct JSON, and each other body is a text, which only the path {@code $} gives.
	 * <p>
	 * The time limit starts when a thread of the pool starts the evaluation. The wait for a free thread and for memory does
	 * not count.
	 *
	 * @param path     the path
	 * @param response the received response
	 * @param limits   the limits of the run
	 * @return the value, or the reason why the path gives none; no kind and no exception shows a part of the response
	 * @throws CancellationException when the waiting thread is interrupted, for example because its node is cancelled.
	 *                               The thread keeps its interrupt flag, and the exception has no cause. Also when
	 *                               {@link #close()} stops the evaluation, and for each call after it.
	 */
	public PathValue value(InvokerPath path, ReceivedResponse response, PathLimits limits) {
		return evaluate(limits, reader -> reader.value(path, response));
	}

	/**
	 * Gives the JSON value that a path finds in a value that is a text, for example in a credential, with the same wait as
	 * {@link #value}. The text is never read as JSON, so it has no place in it: only the path {@code $} gives the text, and
	 * a wildcard gives an empty list.
	 * <p>
	 * The evaluation makes no JSON text, also not for a part of it. The JSON library keeps its buffers for each thread and
	 * does not clear them, so a credential would stay in the memory of a thread of the pool after the answer.
	 *
	 * @param text   the value. The size limit of a body is the limit of its bytes in UTF-8, and it applies to each path.
	 * @param path   the path; its source has no meaning here
	 * @param limits the limits of the run
	 * @return a {@link PathValue.Found}, or the reason why the path gives no value; never a {@link PathValue.JsonText}, and
	 *         never a {@link PathValue.NotReadable}. No kind and no exception shows a part of the text.
	 * @throws CancellationException as {@link #value} does
	 */
	public PathValue valueInText(String text, InvokerPath path, PathLimits limits) {
		return evaluate(limits, reader -> reader.valueInText(text, path));
	}

	/**
	 * Gives the JSON text of the value that {@link #value} finds, with the same rules and the same wait. The time limit
	 * is for the evaluation and the text together. The text is written on the thread of the evaluation, because it can
	 * be much larger than the body: a path such as {@code $..*} gives 1 part of the body many times.
	 *
	 * @param path     the path
	 * @param response the received response
	 * @param limits   the limits of the run
	 * @return a {@link PathValue.JsonText}, or the reason why the path gives no value; never a {@link PathValue.Found}.
	 *         No kind and no exception shows a part of the response.
	 * @throws CancellationException as {@link #value} does
	 */
	public PathValue jsonText(InvokerPath path, ReceivedResponse response, PathLimits limits) {
		return evaluate(limits, reader -> reader.jsonText(path, response));
	}

	/**
	 * Keeps a body for more than 1 path, so that all of them need 1 parse. The first path of
	 * {@link #jsonText(InvokerPath, KeptBody, PathLimits)} parses the body. The JSON value of a large body then stays in the
	 * memory budget until {@link KeptBody#close()}. An evaluation that waits for memory can end it before that, and then the
	 * memory comes back when no path reads the JSON value any more. The next path parses the body again, in the order of the
	 * evaluations that wait for memory.
	 *
	 * @param response the received response
	 * @return the body, which the caller closes after its last path
	 */
	public KeptBody keep(ReceivedResponse response) {
		return new KeptBody(reader -> reader.bodyOf(response), memory.sharedValue());
	}

	/**
	 * Keeps a JSON text for more than 1 path, for example the text of a list that each round of a LOOP reads. All paths of
	 * {@link #valuesIn} need 1 parse of the text, as the paths of a body do.
	 *
	 * @param json a text of {@link #jsonText(InvokerPath, KeptBody, PathLimits)}, of {@link #jsonTextIn} or of
	 *             {@link #bodyText}
	 * @return the text, which the caller closes after its last path
	 */
	public KeptBody keep(PathValue.JsonText json) {
		return new KeptBody(reader -> reader.valueOf(json), memory.sharedValue());
	}

	/**
	 * Gives the JSON text of the value that a path finds in a kept body, with the rules, the limits and the wait of
	 * {@link #jsonText(InvokerPath, ReceivedResponse, PathLimits)}. The memory of the parse counts for each path, also when
	 * the path needs no new parse. So the answer does not depend on the paths before it.
	 *
	 * @param path   a path of the body
	 * @param body   the kept body, which is not closed
	 * @param limits the limits of the run
	 * @return a {@link PathValue.JsonText}, or the reason why the path gives no value; never a {@link PathValue.Found}.
	 *         No kind and no exception shows a part of the body.
	 * @throws CancellationException as {@link #value} does
	 */
	public PathValue jsonText(InvokerPath path, KeptBody body, PathLimits limits) {
		return evaluate(limits, List.of(body), (reader, memory) -> reader.jsonText(path, body, memory));
	}

	/**
	 * Gives the JSON text of the value that a path finds in a JSON value that is no response, for example in the body of a
	 * request. The value has the rules and the limits of a response body with a JSON media type, and its size is the one of
	 * its compact JSON text. The time limit is for the evaluation and the texts together.
	 *
	 * @param json   the JSON value, as {@link PathValue.Found} describes it. For a path of the headers, it is an object with
	 *               the text of each header, and 2 names that differ only in the case are 1 header with 2 values. The
	 *               caller changes it only after the end of this method.
	 * @param path   the path
	 * @param limits the limits of the run
	 * @return a {@link PathValue.JsonText}, or the reason why the path gives no value; never a {@link PathValue.Found}, and
	 *         never a {@link PathValue.NotReadable}. No kind and no exception shows a part of the JSON value.
	 * @throws CancellationException as {@link #value} does
	 */
	public PathValue jsonTextIn(Object json, InvokerPath path, PathLimits limits) {
		return evaluate(limits, reader -> reader.jsonTextIn(json, path));
	}

	/**
	 * Gives the JSON text of a value that is not a part of a response, for example of an element in the list of a LOOP.
	 *
	 * @param value  the JSON value, as {@link PathValue.Found} describes it
	 * @param limits the limits of the run
	 * @return a {@link PathValue.JsonText}, or the limit that the text went above: the time, the memory, or the levels,
	 *         for a value with more than {@value RunJson#MAX_VALUE_DEPTH} levels
	 * @throws CancellationException as {@link #value} does
	 */
	public PathValue jsonText(Object value, PathLimits limits) {
		return evaluate(limits, reader -> reader.jsonText(value));
	}

	/**
	 * Gives the JSON text of a full kept body, for a path that the caller does not know yet. {@link #values} then finds the
	 * same value in the text as {@link #value} finds in the response. The parse of the body is the one of
	 * {@link #jsonText(InvokerPath, KeptBody, PathLimits)}, and it counts in the same way.
	 *
	 * @param body   the kept body, which is not closed
	 * @param limits the limits of the run
	 * @return a {@link PathValue.JsonText}; {@link PathValue.NotReadable} for a body that is a text, in which only the
	 *         path {@code $} finds a value; or the limit that the body or its text went above
	 * @throws CancellationException as {@link #value} does
	 */
	public PathValue bodyText(KeptBody body, PathLimits limits) {
		return evaluate(limits, List.of(body), (reader, memory) -> reader.bodyText(body, memory));
	}

	/**
	 * Gives the value that a path finds in each of the JSON texts of 1 answer, in new objects and arrays. The time limit
	 * and the memory limit are for all texts together.
	 * <p>
	 * The full values of texts with {@value EvaluationGuard#LONG_TEXT} characters or less together need little time and
	 * memory, so the calling thread reads them: most values are small, and they do not wait for the evaluations of other
	 * callers. A thread of the pool does each other read, because a value can need many times the memory of its text.
	 *
	 * @param path   the path; {@code $} for the full value of each text. Its source has no meaning here.
	 * @param texts  texts of {@link #jsonText(InvokerPath, ReceivedResponse, PathLimits)}, of {@link #jsonTextIn}, of
	 *               {@link #jsonText(Object, PathLimits)} or of {@link #bodyText}
	 * @param limits the limits of the run
	 * @return for each text, in the order of the texts, the value or the reason why the path gives none
	 * @throws CancellationException for a read on a thread of the pool, as {@link #value} does
	 */
	public List<PathValue> values(InvokerPath path, List<PathValue.JsonText> texts, PathLimits limits) {
		if (texts.isEmpty()) {
			return List.of();
		}
		if (path.namesTheFullDocument()
				&& texts.stream().mapToLong(json -> json.text().length()).sum() <= EvaluationGuard.LONG_TEXT) {
			return texts.stream()
				.<PathValue>map(json -> new PathValue.Found(RunJson.valueOf(json.text())))
				.toList();
		}
		return evaluate(limits, reader -> reader.values(path, texts));
	}

	/**
	 * Evaluates the error conditions of an operation of an invoker for a response of a run. The conditions of 1 response of
	 * the operation count, and each one applies by the same rules as in {@link #errorConditionApplies}. The limits of the
	 * run and the wait are the ones of {@link #value}.
	 *
	 * @param responses the responses of the operation, each with its error conditions
	 * @param response  the received response
	 * @param limits    the limits of the run
	 * @return what the conditions tell. Without a condition for the status code, no thread reads the response.
	 * @throws CancellationException as {@link #value} does
	 */
	public ConditionsResult conditions(List<Response> responses, ReceivedResponse response, PathLimits limits) {
		if (ResponsePath.conditionsOf(responses, response.statusCode()).isEmpty()) {
			return new ConditionsResult.DoesNotApply();
		}
		return evaluate(limits, reader -> reader.conditions(responses, response));
	}

	/**
	 * Evaluates the error conditions of an operation of an invoker and the paths of its pagination for 1 page of a list,
	 * with 1 parse of the body. The conditions have the rules of {@link #conditions}. The time limit and the memory limit
	 * are for the conditions, the paths and the JSON texts together.
	 *
	 * @param responses         the responses of the operation, each with its error conditions
	 * @param paths             the paths of the pagination
	 * @param page              the received response
	 * @param withTheOtherParts {@code true} to get also the JSON text around the page array, for example for the first page,
	 *                          whose body gets the array elements of all pages
	 * @param limits            the limits of the run
	 * @return the values of the paths, or the reason why there are none. An error condition that applies comes before each
	 *         other reason.
	 * @throws CancellationException as {@link #value} does
	 */
	public PageReading page(List<Response> responses, PagePaths paths, ReceivedResponse page, boolean withTheOtherParts,
			PathLimits limits) {
		return evaluate(limits, reader -> reader.page(responses, paths, page, withTheOtherParts));
	}

	/**
	 * Gives the value that a path finds in each of the kept JSON texts of 1 answer, in new objects and arrays, as
	 * {@link #values} does. The time limit and the memory limit are for all texts together, and the parse of each text counts
	 * also when this evaluation needs no new parse. The caller can close a text during this call, and the text still gives its
	 * value.
	 *
	 * @param path   the path. Its source has no meaning here.
	 * @param texts  texts of {@link #keep(PathValue.JsonText)}
	 * @param limits the limits of the run
	 * @return for each text, in the order of the texts, the value or the reason why the path gives none
	 * @throws CancellationException as {@link #value} does
	 */
	public List<PathValue> valuesIn(InvokerPath path, List<KeptBody> texts, PathLimits limits) {
		return evaluate(limits, texts, (reader, memory) -> reader.valuesIn(path, texts, memory));
	}

	private <T> T evaluate(PathLimits limits, Function<PathValueReader, T> evaluation) {
		return evaluate(limits, List.of(), (reader, _) -> evaluation.apply(reader));
	}

	/**
	 * Runs an evaluation of a run on a thread of the pool and waits for its result without a deadline.
	 *
	 * @param limits     the limits of the run
	 * @param bodies     the kept bodies that the evaluation reads
	 * @param evaluation the evaluation; it gets the reader with these limits, for the thread that runs it, and the memory
	 *                   from which a kept body gets its part, or {@code null} when it cannot get one
	 */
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
			// The guard ended the evaluation at the interrupt, so its result is not the one of a limit of the run.
			throw new CancellationException(STOPPED);
		}
		return result;
	}

	/**
	 * Stops the threads of the pool, also those that evaluate; the guard of an evaluation does not wait for them. An
	 * evaluation that waits for a thread or for memory gets none, so its caller does not wait for it either. It also closes
	 * the memory budget for all its users.
	 */
	@Override
	public void close() {
		steps.close();
	}

	/**
	 * Runs the evaluation of a request on a thread of the pool and waits for its result.
	 *
	 * @param timeLimit  the time limit of the caller, which the evaluation also reads
	 * @param evaluation the evaluation; it gets the guard of the thread that runs it
	 */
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
			// The close ended the wait for a thread or for memory, or came before it, so the evaluation does not end.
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
