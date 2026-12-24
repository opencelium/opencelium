package io.opencelium.execution.path;

import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import io.opencelium.execution.path.MemoryBudget.Portion;
import io.opencelium.execution.path.MemoryBudget.SharedValue;
import io.opencelium.execution.path.ResponseDocuments.Document;

/**
 * A body that more than 1 path reads, or a JSON text that a run keeps. {@link EvaluationThreads#keep} makes it, and its
 * JSON value is in the memory budget of the evaluations while the budget has space for it. The body can be a credential,
 * so its text form shows nothing of it. Paths on different threads can read it at the same time.
 * <p>
 * The first evaluation with much memory parses the body, in its own limits and with its own memory. The memory of the
 * parse then goes to this object, and each later path counts it too. A small body stays without a JSON value: each path
 * parses it in the small part of its memory.
 */
public final class KeptBody implements AutoCloseable {

	private final Function<PathValueReader, Document> parse;

	private final SharedValue<ParsedBody> parsed;

	private final Lock parsing = new ReentrantLock();

	/**
	 * @param parse  parses the body in the limits of the reader, on its thread
	 * @param parsed the place in the memory budget for the JSON value
	 */
	KeptBody(Function<PathValueReader, Document> parse, SharedValue<ParsedBody> parsed) {
		this.parse = parse;
		this.parsed = parsed;
	}

	/**
	 * A caller holds this lock while its evaluation parses the body, so the callers after it wait for the JSON value and do
	 * not parse the body too. No evaluation asks for the lock, so its holder can wait for memory and for a thread.
	 */
	Lock parsing() {
		return parsing;
	}

	/** @return {@code true} when a path can use the JSON value now */
	boolean isParsed() {
		return parsed.isPresent();
	}

	/** @return the body as a path reads it, in new objects and arrays */
	Document parse(PathValueReader reader) {
		return parse.apply(reader);
	}

	/**
	 * @param maxResponseBytes the size limit of the path
	 * @return the parsed body, until the caller calls {@link #release()}; empty when it is not in the budget, or when an
	 *         evaluation waits for its memory. Also when a path with another size limit parsed it, because the size limit can
	 *         change the result.
	 */
	Optional<ParsedBody> use(long maxResponseBytes) {
		Optional<ParsedBody> used = parsed.use();
		if (used.isPresent() && used.get().maxResponseBytes() != maxResponseBytes) {
			release();
			return Optional.empty();
		}
		return used;
	}

	/**
	 * Keeps the parsed body for the next paths, when this object is not closed and no path uses a JSON value of it from
	 * before. The evaluation that parsed the body uses it until its memory comes back, without a call of
	 * {@link #release()}.
	 *
	 * @param memory the memory of the evaluation that parsed the body
	 */
	void keep(ParsedBody body, Portion memory) {
		parsed.keep(body, body.bytes(), memory);
	}

	/** Ends 1 use of the parsed body that {@link #use} gave. */
	void release() {
		parsed.release();
	}

	/**
	 * Gives the memory of the JSON value back to the budget, after the last path of the body. When a cancelled path still
	 * reads the value, the memory comes back at the end of that path. A second call has no effect. A path that comes after
	 * the close still gets its answer, but its parse does not stay.
	 */
	@Override
	public void close() {
		parsed.close();
	}

	/**
	 * The result of a parse, which can also be a text or a limit.
	 *
	 * @param document         the body as a path reads it
	 * @param bytes            the memory that the parse allocated
	 * @param maxResponseBytes the size limit of the path that parsed the body
	 */
	record ParsedBody(Document document, long bytes, long maxResponseBytes) {

	}

}
