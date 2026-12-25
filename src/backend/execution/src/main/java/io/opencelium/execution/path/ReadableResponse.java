package io.opencelium.execution.path;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.opencelium.execution.path.ResponseDocuments.Document;
import io.opencelium.execution.path.ResponseDocuments.TextAndParts;

/**
 * Gives the texts of the values that a path finds in 1 received response, for an operation of a request, for example the
 * error conditions of a response. {@link ResponseDocuments} makes the documents that a path reads. A body is a document
 * only when it has {@value #MAX_JSON_BYTES} bytes or less in UTF-8, and it is JSON of at most
 * {@value ResponseDocuments#MAX_JSON_DEPTH} nesting levels. In a run, the limit of the bytes and the JSON reader are the
 * ones of the run.
 * <p>
 * Jayway evaluates a path in full, and the class gives the values that it found 1 at a time to a test, in the order
 * that the path finds them, and it stops at the first value that decides. The value of a function is its result and not
 * its inputs. The text of an object or an array is its compact JSON text, and the class writes it only when a test
 * needs it. A caller that needs 1 simple value, for example a token, gets the text of the first text, number or boolean
 * that a path finds, and never the text of an object or an array. A path can find very many values, and the text of
 * each object or array is as long as the object or the array, so the evaluation of 1 path has the limits of
 * {@link EvaluationGuard}: the time limit of the request, and 128 MB of memory. The walk of Jayway and the writer of a
 * text check them, and the parse checks the time limit. The memory of the parse is no part of the measure: the limit of
 * 1 MB for the body bounds it, and the document serves all paths. When the memory limit ends, or when Jayway fails,
 * the path gives no result: no value, and a condition on it does not apply. When the time limit ends, the evaluation
 * throws {@link PathTimeLimitException}.
 * <p>
 * The class is for 1 thread, which must be the thread of the guard. No exception that it throws or catches is kept,
 * because its message can hold a part of a path or of a value.
 */
final class ReadableResponse {

	/** The largest body, in bytes of its text in UTF-8, that a path {@code body.$} reads: 1 MB. */
	static final int MAX_JSON_BYTES = 1024 * 1024;

	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder()
				.maxNestingDepth(ResponseDocuments.MAX_JSON_DEPTH)
				.build())
			.build())
		.build();

	private final ReceivedResponse response;

	private final EvaluationGuard guard;

	private final ResponseDocuments documents;

	/** A path gave no result because of a limit. */
	private boolean aboveALimit;

	/**
	 * @param response the received response
	 * @param guard    the limits of the evaluation, of the thread that uses this object
	 */
	ReadableResponse(ReceivedResponse response, EvaluationGuard guard) {
		this(response, MAX_JSON_BYTES, JSON.getFactory(), guard);
	}

	private ReadableResponse(ReceivedResponse response, long maxJsonBytes, JsonFactory jsonReader,
			EvaluationGuard guard) {
		this.response = Objects.requireNonNull(response, "response");
		this.guard = Objects.requireNonNull(guard, "guard");
		BodyTexts texts = new BodyTexts(guard);
		this.documents = new ResponseDocuments(response, maxJsonBytes, jsonReader, texts::newObject, texts::newArray,
				guard);
	}

	/**
	 * @param response     the received response
	 * @param maxJsonBytes the largest body with a JSON media type that a path of the run reads, in bytes of its text in
	 *                     UTF-8
	 * @param guard        the limits of the evaluation, of the thread that uses this object
	 */
	static ReadableResponse inARun(ReceivedResponse response, long maxJsonBytes, EvaluationGuard guard) {
		return new ReadableResponse(response, maxJsonBytes, RunJson.BODIES, guard);
	}

	/**
	 * @return {@code true} when a path gave no result because the body or the evaluation of the path is above a limit, so
	 *         the answer for this path is not known; also when the JVM cannot measure the memory
	 */
	boolean isAboveALimit() {
		return aboveALimit;
	}

	/** @return the documents of the response, for a caller that reads more than texts with the same parse */
	ResponseDocuments documents() {
		return documents;
	}

	/** @return the body of the response as text */
	String bodyText() {
		return response.body();
	}

	/** @throws PathTimeLimitException when the time limit has ended */
	void checkTimeLimit() {
		guard.checkNow();
	}

	/**
	 * @param path a path of the invoker format
	 * @return the text of each value that the path finds, without the nulls, in the order that the path finds them;
	 *         empty when it finds none, and also when the path gives no result
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	List<String> values(InvokerPath path) {
		List<String> texts = new ArrayList<>();
		Examined examined = examine(path, text -> {
			texts.add(text);
			return false;
		});
		// A path that gives no result gives no value, also when the limit ended after some values.
		return examined == Examined.NO_RESULT ? List.of() : texts;
	}

	/**
	 * @param path a path of the invoker format
	 * @return {@link Existence#FOUND} when the path finds a value that is not null; the evaluation stops at the first
	 *         one and writes no text. {@link Existence#ABSENT} when the path found none, and
	 *         {@link Existence#UNKNOWN} when the path gives no result.
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	Existence existence(InvokerPath path) {
		return switch (examine(path, null)) {
			case DECIDED -> Existence.FOUND;
			case UNDECIDED -> Existence.ABSENT;
			case NO_RESULT -> Existence.UNKNOWN;
		};
	}

	/**
	 * @param path a path of the invoker format
	 * @param test the test of the text of a value
	 * @return {@code true} when the text of a value that the path finds satisfies the test; the values come to the test
	 *         in the order that the path finds them, and the evaluation stops at the first that satisfies it
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	boolean anyValue(InvokerPath path, Predicate<String> test) {
		return examine(path, Objects.requireNonNull(test, "test")) == Examined.DECIDED;
	}

	/**
	 * @param path a path of the invoker format
	 * @return the text of the first value that the path finds that is a text, a number, {@code true} or {@code false},
	 *         or the text of {@code header.$.cookies} or {@code header.$.link}, in the order that the path finds the
	 *         values; a value that is null, an object or an array is skipped, and its text is never written. Empty when
	 *         the path finds no such value, also when it gives no result.
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	Optional<String> firstScalarText(InvokerPath path) {
		List<String> found = new ArrayList<>(1);
		examineValues(path, value -> {
			if (value instanceof String || value instanceof Number || value instanceof Boolean
					|| value instanceof TextAndParts) {
				found.add(textOf(value));
				return true;
			}
			return false;
		});
		return found.stream().findFirst();
	}

	/**
	 * Evaluates the path, and gives the text of each value to the test.
	 *
	 * @param test the test of the text of a value; {@code null} when the first value that is not null decides, which
	 *             needs no text
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	private Examined examine(InvokerPath path, Predicate<String> test) {
		return examineValues(path, test == null ? value -> true : value -> test.test(textOf(value)));
	}

	/**
	 * Evaluates the path, and gives each value that is not null to the test, in the order that the path finds them.
	 *
	 * @param decides the test of a value; the evaluation stops at the first value that it accepts
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	private Examined examineValues(InvokerPath path, Predicate<Object> decides) {
		guard.checkNow();
		// The parse is no part of the memory of the path: the limit of 1 MB for the body bounds it, and a later path
		// reads the same document. Only a guard that counts all parts can end the memory here, at its limit or when the
		// JVM loses the measure. The evaluation then starts again with a guard that counts each path alone.
		Document document = documents.of(path.source());
		if (!(document instanceof Document.Json(Object root))) {
			aboveALimit |= document instanceof Document.AboveLimit;
			return Examined.NO_RESULT;
		}
		if (!guard.startPath()) {
			aboveALimit = true;
			return Examined.NO_RESULT;
		}
		try {
			if (root == null) {
				return Examined.UNDECIDED;
			}
			Object result = documents.find(path, root);
			// A path that names 1 place gives the value, also when it is an array; another path gives a list.
			List<?> found = !path.isDefinite() && result instanceof List<?> list ? list
					: Collections.singletonList(result);
			for (Object value : found) {
				if (value != null && decides.test(value)) {
					return Examined.DECIDED;
				}
			}
			return Examined.UNDECIDED;
		}
		catch (PathTimeLimitException timeLimitEnded) {
			throw timeLimitEnded;
		}
		catch (PathMemoryLimitException | PathComparisonLimitException | StackOverflowError limitEnded) {
			// The stack is memory of the thread too. A path with filters in each other can use all of it.
			aboveALimit = true;
			return Examined.NO_RESULT;
		}
		catch (RuntimeException failure) {
			// A failure of Jayway. The exception is not kept: its message can hold a part of the path or of a value.
			return Examined.NO_RESULT;
		}
		finally {
			guard.endPath();
		}
	}

	/**
	 * The text of a value: a text as it is, the cookies and the links as the text of the header, a number or a boolean as
	 * its JSON text, and an object or an array as compact JSON.
	 *
	 * @throws PathMemoryLimitException when the memory limit ends while the text is written
	 * @throws PathTimeLimitException   when the time limit ends while the text is written
	 */
	private String textOf(Object value) {
		if (value instanceof String text) {
			return text;
		}
		if (value instanceof TextAndParts header) {
			return header.headerText();
		}
		if (!(value instanceof Map || value instanceof Collection)) {
			return String.valueOf(value);
		}
		guard.checkNow();
		GuardedWriter writer = new GuardedWriter(guard);
		try {
			JSON.writeValue(writer, value);
		}
		catch (IOException stopped) {
			// A limit ended while the text was written, which the check tells; the exception is not kept, because its
			// message can hold a part of the value.
			guard.checkNow();
			throw new IllegalStateException("The text of a value cannot be written.");
		}
		return writer.text();
	}

	/** The answer of {@link #existence}. */
	enum Existence {

		/** The path finds a value that is not null. */
		FOUND,

		/** The path finds no value that is not null. */
		ABSENT,

		/** The path gives no result, so the answer is not known. */
		UNKNOWN

	}

	/** The end of the evaluation of 1 path. */
	private enum Examined {

		/** A value decided: the first value that is not null, or the first that the test accepts. */
		DECIDED,

		/** The path was read in full, and no value decided. */
		UNDECIDED,

		/** The path gives no result: its document is missing, Jayway failed, or the memory limit ended. */
		NO_RESULT

	}

	/**
	 * A writer that keeps its text and checks the limits of the evaluation in each part that it gets, so that the text
	 * of a large value stops at a limit. It throws {@link WritingStopped} because the JSON writer passes an
	 * {@link IOException} on as it is.
	 */
	private static final class GuardedWriter extends Writer {

		private final GuardedBuilder text;

		GuardedWriter(EvaluationGuard guard) {
			this.text = new GuardedBuilder(guard);
		}

		@Override
		public void write(char[] buffer, int offset, int length) throws IOException {
			if (!text.append(buffer, offset, length)) {
				throw new WritingStopped();
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

		/**
		 * @return the text that the writer has kept
		 * @throws PathMemoryLimitException when the copy of the text would be above the memory limit
		 * @throws PathTimeLimitException   when the time limit has ended
		 */
		String text() {
			return text.complete();
		}

		/** Only the length: the text is a part of the response, which can hold a credential. */
		@Override
		public String toString() {
			return "GuardedWriter[length=" + text.length() + "]";
		}

	}

	/** A limit of the evaluation has ended while the writer wrote a text. It has no message and no stack trace. */
	private static final class WritingStopped extends IOException {

		private static final long serialVersionUID = 1L;

		@Override
		public synchronized Throwable fillInStackTrace() {
			return this;
		}

	}

}
