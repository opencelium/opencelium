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

final class ReadableResponse {

	/** The full limit of a request does not count the parse: {@link EvaluationSteps} has only 64 MB for it. */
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

	private boolean aboveALimit;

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

	static ReadableResponse inARun(ReceivedResponse response, long maxJsonBytes, EvaluationGuard guard) {
		return new ReadableResponse(response, maxJsonBytes, RunJson.BODIES, guard);
	}

	boolean isAboveALimit() {
		return aboveALimit;
	}

	ResponseDocuments documents() {
		return documents;
	}

	String bodyText() {
		return response.body();
	}

	void checkTimeLimit() {
		guard.checkNow();
	}

	List<String> values(InvokerPath path) {
		List<String> texts = new ArrayList<>();
		Examined examined = examine(path, text -> {
			texts.add(text);
			return false;
		});
		return examined == Examined.NO_RESULT ? List.of() : texts;
	}

	Existence existence(InvokerPath path) {
		return switch (examine(path, null)) {
			case DECIDED -> Existence.FOUND;
			case UNDECIDED -> Existence.ABSENT;
			case NO_RESULT -> Existence.UNKNOWN;
		};
	}

	boolean anyValue(InvokerPath path, Predicate<String> test) {
		return examine(path, Objects.requireNonNull(test, "test")) == Examined.DECIDED;
	}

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

	private Examined examine(InvokerPath path, Predicate<String> test) {
		return examineValues(path, test == null ? value -> true : value -> test.test(textOf(value)));
	}

	private Examined examineValues(InvokerPath path, Predicate<Object> decides) {
		guard.checkNow();
		// Before startPath(): a guard for each path must not count the parse, which the size limit of the body bounds.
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
			// A path with filters in each other can use the full stack of the thread.
			aboveALimit = true;
			return Examined.NO_RESULT;
		}
		catch (RuntimeException failure) {
			// Its message can hold a part of the path or of a value, so no log line and no exception may repeat it.
			return Examined.NO_RESULT;
		}
		finally {
			guard.endPath();
		}
	}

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
			guard.checkNow();
			// No cause: its message can hold a part of the value.
			throw new IllegalStateException("The text of a value cannot be written.");
		}
		return writer.text();
	}

	enum Existence {

		FOUND,

		ABSENT,

		/** Not {@link #ABSENT}: without a result, a condition with {@code exists="false"} must not apply. */
		UNKNOWN

	}

	private enum Examined {

		DECIDED,

		UNDECIDED,

		NO_RESULT

	}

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

		String text() {
			return text.complete();
		}

		/** Only the length: the text is a part of the response, which can hold a credential. */
		@Override
		public String toString() {
			return "GuardedWriter[length=" + text.length() + "]";
		}

	}

	/** An {@link IOException}, because the JSON writer passes it on as it is. */
	private static final class WritingStopped extends IOException {

		private static final long serialVersionUID = 1L;

		@Override
		public synchronized Throwable fillInStackTrace() {
			return this;
		}

	}

}
