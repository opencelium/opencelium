package io.opencelium.execution.path;

import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import io.opencelium.execution.path.MemoryBudget.Portion;
import io.opencelium.execution.path.MemoryBudget.SharedValue;
import io.opencelium.execution.path.ResponseDocuments.Document;

public final class KeptBody implements AutoCloseable {

	private final Function<PathValueReader, Document> parse;

	private final SharedValue<ParsedBody> parsed;

	private final Lock parsing = new ReentrantLock();

	KeptBody(Function<PathValueReader, Document> parse, SharedValue<ParsedBody> parsed) {
		this.parse = parse;
		this.parsed = parsed;
	}

	/**
	 * A caller holds it while its evaluation parses the body, so that the next callers wait for the JSON value. No
	 * evaluation asks for this lock, so its holder can wait for memory and for a thread.
	 */
	Lock parsing() {
		return parsing;
	}

	boolean isParsed() {
		return parsed.isPresent();
	}

	Document parse(PathValueReader reader) {
		return parse.apply(reader);
	}

	Optional<ParsedBody> use(long maxResponseBytes) {
		Optional<ParsedBody> used = parsed.use();
		// Another size limit can give another result of the parse.
		if (used.isPresent() && used.get().maxResponseBytes() != maxResponseBytes) {
			release();
			return Optional.empty();
		}
		return used;
	}

	void keep(ParsedBody body, Portion memory) {
		parsed.keep(body, body.bytes(), memory);
	}

	void release() {
		parsed.release();
	}

	@Override
	public void close() {
		parsed.close();
	}

	record ParsedBody(Document document, long bytes, long maxResponseBytes) {

	}

}
