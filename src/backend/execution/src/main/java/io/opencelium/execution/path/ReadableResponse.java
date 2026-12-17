package io.opencelium.execution.path;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;

import io.opencelium.common.invoker.BodyKind;

/**
 * The body and the headers of 1 received response as the JSON documents that a path reads. The body is a document only
 * when the header {@code Content-Type} names a JSON media type, the text has {@value #MAX_JSON_BYTES} bytes or less in
 * UTF-8, and it is JSON of at most 1000 nesting levels; the outer object or array is the first level. The headers are 1
 * object with the header names as keys, which are not case-sensitive, and the values of 1 header joined with
 * {@code ", "}. The key {@code cookies} is an object with the {@code name=value} part of each header
 * {@code Set-Cookie}, and as a text it is these parts with {@code "; "} between them.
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
 * A read builds each document at most once, when a path first needs it. The class is for 1 thread, which must be the
 * thread of the guard. No exception that it throws or catches is kept, because the message of a JSON reader holds a
 * part of the text that it read.
 */
final class ReadableResponse {

	/** The largest body, in bytes of its text in UTF-8, that a path {@code body.$} reads: 1 MB. */
	static final int MAX_JSON_BYTES = 1024 * 1024;

	private static final int MAX_JSON_DEPTH = 1000;

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String SET_COOKIE = "Set-Cookie";

	private static final String COOKIES = "cookies";

	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_JSON_DEPTH).build())
			.build())
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final ParsedBody NOT_JSON = new ParsedBody(false, null);

	private final ReceivedResponse response;

	private final EvaluationGuard guard;

	/**
	 * The configuration of the read. Jayway suppresses the failure of the evaluation of a path in most cases, but not
	 * for a function that gets a value of a type that it cannot use, so {@link #examine} also catches the exception of
	 * the read.
	 */
	private final Configuration read;

	private ParsedBody body;

	private Map<String, Object> headers;

	/**
	 * @param response the received response
	 * @param guard    the limits of the evaluation, of the thread that uses this object
	 */
	ReadableResponse(ReceivedResponse response, EvaluationGuard guard) {
		this.response = Objects.requireNonNull(response, "response");
		this.guard = Objects.requireNonNull(guard, "guard");
		this.read = Configuration.builder()
			.jsonProvider(new GuardedJsonProvider(guard))
			.options(Option.SUPPRESS_EXCEPTIONS)
			.build();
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
	 *         or the cookies of {@code header.$.cookies}, in the order that the path finds the values; a value that is
	 *         null, an object or an array is skipped, and its text is never written. Empty when the path finds no such
	 *         value, also when it gives no result.
	 * @throws PathTimeLimitException when the time limit ends during the evaluation
	 */
	Optional<String> firstScalarText(InvokerPath path) {
		List<String> found = new ArrayList<>(1);
		examineValues(path, value -> {
			if (value instanceof String || value instanceof Number || value instanceof Boolean
					|| value instanceof Cookies) {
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
		// reads the same document.
		ParsedBody document = path.source() == PathSource.HEADER ? new ParsedBody(true, headers()) : parsedBody();
		if (!document.json() || !guard.startPath()) {
			return Examined.NO_RESULT;
		}
		try {
			if (document.root() == null) {
				return Examined.UNDECIDED;
			}
			guard.checkNow();
			Object result = JsonPath.compile(path.jsonPath()).read(document.root(), read);
			// Jayway can suppress the exception that a check gave, so the check also reads the state of the guard.
			guard.checkNow();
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
		catch (RuntimeException | StackOverflowError failure) {
			// The memory limit, a failure of Jayway, or a path too deep for the stack. The exception is not kept: its
			// message can hold a part of the path or of a value.
			return Examined.NO_RESULT;
		}
		finally {
			guard.endPath();
		}
	}

	/**
	 * The text of a value: a text as it is, the cookies as the text of the header, a number or a boolean as its JSON
	 * text, and an object or an array as compact JSON.
	 *
	 * @throws PathMemoryLimitException when the memory limit ends while the text is written
	 * @throws PathTimeLimitException   when the time limit ends while the text is written
	 */
	private String textOf(Object value) {
		if (value instanceof String text) {
			return text;
		}
		if (value instanceof Cookies cookies) {
			return cookies.headerText();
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
		guard.checkNow();
		return writer.text();
	}

	private ParsedBody parsedBody() {
		if (body == null) {
			body = parseBody();
		}
		return body;
	}

	private ParsedBody parseBody() {
		if (!hasJsonMediaType() || exceedsJsonLimit(response.body())) {
			return NOT_JSON;
		}
		// The parse of the reader of JSON has no check of its own, so the limits are checked before and after it.
		guard.checkNow();
		try {
			ParsedBody parsed = new ParsedBody(true, JSON.readValue(response.body(), Object.class));
			guard.checkNow();
			return parsed;
		}
		catch (JsonProcessingException unreadable) {
			// The exception is not kept: its message holds a part of the body.
			return NOT_JSON;
		}
	}

	/** @return {@code true} when the text has more than {@value #MAX_JSON_BYTES} bytes in UTF-8 */
	private static boolean exceedsJsonLimit(String text) {
		// Each character has at least 1 byte, so a longer text is too large without a count.
		if (text.length() > MAX_JSON_BYTES) {
			return true;
		}
		long bytes = 0;
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character < 0x80) {
				bytes++;
			}
			else if (character < 0x800) {
				bytes += 2;
			}
			else if (Character.isHighSurrogate(character) && i + 1 < text.length()
					&& Character.isLowSurrogate(text.charAt(i + 1))) {
				bytes += 4;
				i++;
			}
			else {
				bytes += 3;
			}
			if (bytes > MAX_JSON_BYTES) {
				return true;
			}
		}
		return false;
	}

	/** The first value of the header {@code Content-Type}, whatever the case of its name, names a JSON media type. */
	private boolean hasJsonMediaType() {
		for (Map.Entry<String, List<String>> header : response.headers().entrySet()) {
			if (CONTENT_TYPE.equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
				return BodyKind.of(header.getValue().get(0)).filter(BodyKind.JSON::equals).isPresent();
			}
		}
		return false;
	}

	private Map<String, Object> headers() {
		if (headers == null) {
			headers = headerDocument();
		}
		return headers;
	}

	private Map<String, Object> headerDocument() {
		Map<String, Object> document = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		List<String> cookiePairs = new ArrayList<>();
		Map<String, Object> cookiesByName = new LinkedHashMap<>();
		response.headers().forEach((name, values) -> {
			document.put(name, String.join(", ", values));
			if (SET_COOKIE.equalsIgnoreCase(name)) {
				values.forEach(value -> addCookie(value, cookiePairs, cookiesByName));
			}
		});
		if (!cookiePairs.isEmpty()) {
			document.put(COOKIES, new Cookies(cookiesByName, String.join("; ", cookiePairs)));
		}
		return document;
	}

	/** The part of a {@code Set-Cookie} value before its first {@code ;} is the pair; a pair without a name is none. */
	private static void addCookie(String setCookie, List<String> pairs, Map<String, Object> byName) {
		int end = setCookie.indexOf(';');
		String pair = (end < 0 ? setCookie : setCookie.substring(0, end)).trim();
		int equals = pair.indexOf('=');
		if (equals > 0) {
			pairs.add(pair);
			byName.put(pair.substring(0, equals).trim(), pair.substring(equals + 1).trim());
		}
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

		private final StringBuilder text = new StringBuilder();

		private final EvaluationGuard guard;

		GuardedWriter(EvaluationGuard guard) {
			this.guard = guard;
		}

		@Override
		public void write(char[] buffer, int offset, int length) throws IOException {
			if (guard.hasStopped()) {
				throw new WritingStopped();
			}
			text.append(buffer, offset, length);
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

		/** @return the text that the writer has kept */
		String text() {
			return text.toString();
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

	/**
	 * The body of a response as a document.
	 *
	 * @param json {@code true} when the body is a JSON document
	 * @param root the document: maps, lists, texts, numbers and booleans; {@code null} for the JSON value {@code null}
	 *             and when the body is no JSON document
	 */
	private record ParsedBody(boolean json, Object root) {

		/** Only the flag: the document can hold a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "ParsedBody[json=" + json + "]";
		}

	}

	/**
	 * The cookies of the headers {@code Set-Cookie}: a path reads them by name as the keys of an object, and as the
	 * text of the header {@code cookies}.
	 */
	private static final class Cookies extends LinkedHashMap<String, Object> {

		private static final long serialVersionUID = 1L;

		private final String headerText;

		Cookies(Map<String, Object> byName, String headerText) {
			super(byName);
			this.headerText = headerText;
		}

		/** @return the {@code name=value} part of each cookie, with {@code "; "} between them */
		String headerText() {
			return headerText;
		}

		/** Only the number of cookies: a cookie value can be a credential, and a log line shows a map. */
		@Override
		public String toString() {
			return "Cookies[count=" + size() + "]";
		}

	}

}
