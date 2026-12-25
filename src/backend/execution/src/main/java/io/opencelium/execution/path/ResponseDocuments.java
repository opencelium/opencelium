package io.opencelium.execution.path;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.Option;
import com.jayway.jsonpath.internal.path.PathCompiler;

import io.opencelium.common.invoker.BodyKind;

/**
 * The body and the headers of 1 received response as the JSON documents that a path reads. The body is a document only
 * when the header {@code Content-Type} names a JSON media type, the text is not larger than the limit of the caller, and
 * the JSON reader of the caller can read it. The headers are 1 object with the header names as keys, which are not
 * case-sensitive, and the values of 1 header joined with {@code ", "}. 2 names that differ only in the case are 1 header.
 * The key {@code cookies} is an object with the {@code name=value} part of each header {@code Set-Cookie}, and as a text
 * it is these parts with {@code "; "} between them. The header {@code Link} is a text as each other header, and also an
 * object with the URL of each link by its relation type. The caller gives the types of the objects and of the arrays of
 * the body, because their text form is different for a run and for an operation of a request.
 * <p>
 * The parse of the body, the object of the headers and the walk of a path check the limits of {@link EvaluationGuard}. The class builds each
 * document at most once, when a path first needs it. It is for 1 thread, which must be the thread of the guard. No
 * exception that it catches is kept, because the message of a JSON reader holds a part of the text that it read.
 */
final class ResponseDocuments {

	/** The levels of a body that a JSON reader of this package permits. The outer object or array is the first level. */
	static final int MAX_JSON_DEPTH = 1000;

	/**
	 * The JSON reader collects a long text in parts, and then copies it into a builder, which can have 1 byte for each
	 * character first and then 2, and from there into the text. Together these copies have 5 bytes or less for each
	 * character.
	 */
	private static final long BYTES_OF_A_COPIED_CHARACTER = 5;

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String SET_COOKIE = "Set-Cookie";

	private static final String COOKIES = "cookies";

	private static final String LINK = "Link";

	private final ReceivedResponse response;

	private final long maxJsonBytes;

	private final JsonFactory jsonReader;

	private final Supplier<? extends Map<String, Object>> newObject;

	private final Supplier<? extends List<Object>> newArray;

	private final EvaluationGuard guard;

	private Document body;

	private Document headers;

	/**
	 * @param response     the received response
	 * @param maxJsonBytes the largest body with a JSON media type that is read, in bytes of its text in UTF-8
	 * @param jsonReader   reads the text of a body with a JSON media type
	 * @param newObject    makes an empty object of the body, which keeps the order of its names
	 * @param newArray     makes an empty array of the body
	 * @param guard        the limits of the evaluation, of the thread that uses this object
	 */
	ResponseDocuments(ReceivedResponse response, long maxJsonBytes, JsonFactory jsonReader,
			Supplier<? extends Map<String, Object>> newObject, Supplier<? extends List<Object>> newArray,
			EvaluationGuard guard) {
		this.response = Objects.requireNonNull(response, "response");
		this.maxJsonBytes = maxJsonBytes;
		this.jsonReader = Objects.requireNonNull(jsonReader, "jsonReader");
		this.newObject = Objects.requireNonNull(newObject, "newObject");
		this.newArray = Objects.requireNonNull(newArray, "newArray");
		this.guard = Objects.requireNonNull(guard, "guard");
	}

	/**
	 * @return the part of the response that a path with the source reads
	 * @throws PathTimeLimitException   when the time limit ends during the parse of the body
	 * @throws PathMemoryLimitException when the memory limit ends during the parse of the body, and the guard measures it
	 */
	Document of(PathSource source) {
		return switch (source) {
			case BODY -> {
				if (body == null) {
					body = readBody();
				}
				yield body;
			}
			case HEADER -> {
				if (headers == null) {
					headers = new Document.Json(headerDocument());
				}
				yield headers;
			}
		};
	}

	/**
	 * Evaluates a path in a document of this response, as {@link #find(InvokerPath, Object, Supplier, EvaluationGuard)}
	 * does.
	 */
	Object find(InvokerPath path, Object root) {
		return find(path, root, newObject, guard);
	}

	/**
	 * Evaluates a path in full with Jayway.
	 *
	 * @param path      a path of the invoker format
	 * @param root      the document; not {@code null}, because Jayway evaluates no JSON {@code null}
	 * @param newObject makes an empty object of the type that the objects of the document have
	 * @param guard     the limits of the evaluation, of the thread that calls the method
	 * @return the result of Jayway: a list of the values that the path finds; for a path that Jayway calls definite, the
	 *         value itself, or {@code null} when it finds none
	 * @throws PathTimeLimitException       when the time limit ends during the evaluation
	 * @throws PathMemoryLimitException     when the memory limit ends during the evaluation
	 * @throws PathComparisonLimitException when a value is above a limit of {@link ComparedValues}
	 * @throws RuntimeException             when Jayway fails; the message can hold a part of the path or of a value
	 */
	static Object find(InvokerPath path, Object root, Supplier<? extends Map<String, Object>> newObject,
			EvaluationGuard guard) {
		guard.checkNow();
		// Jayway suppresses the failure of the evaluation of a path in most cases, but not for a function that gets a
		// value of a type that it cannot use.
		Configuration walk = Configuration.builder()
			.jsonProvider(new GuardedJsonProvider(newObject, guard, new ComparedValues(path, guard)))
			.options(Option.SUPPRESS_EXCEPTIONS)
			.build();
		// No filter compares the result, so Jayway must not give it to the provider as a compared value.
		Object result = PathCompiler.compile(path.jsonPath()).evaluate(root, root, walk).getValue(false);
		// Jayway can suppress the exception that a check gave, so the check also reads the state of the guard.
		guard.checkNow();
		return result;
	}

	private Document readBody() {
		if (!hasJsonMediaType()) {
			return new Document.Text(response.body());
		}
		if (isLargerThan(response.body(), maxJsonBytes)) {
			return new Document.AboveLimit(ExceededLimit.RESPONSE_SIZE);
		}
		guard.checkNow();
		try (JsonParser parser = jsonReader.createParser(new GuardedReader(response.body(), guard))) {
			Document document = readJson(parser);
			guard.checkNow();
			return document;
		}
		catch (IOException | NumberFormatException unreadable) {
			// The text is no JSON, or the exponent of a number has more digits than the JVM can keep. The exception is
			// not kept: its message holds a part of the body.
			return new Document.Text(response.body());
		}
	}

	private Document readJson(JsonParser parser) throws IOException {
		return switch (read(parser, newObject, newArray, checkOf(guard))) {
			case JsonReadResult.Value(Object root) -> new Document.Json(root);
			case JsonReadResult.NoJson _ -> new Document.Text(response.body());
			case JsonReadResult.TooManyLevels _ -> new Document.AboveLimit(ExceededLimit.LEVELS);
			case JsonReadResult.TooManyDigits _ -> new Document.AboveLimit(ExceededLimit.DIGITS);
		};
	}

	/**
	 * Reads a text that must have exactly 1 value.
	 *
	 * @param parser    the parser of the full text, which has read nothing
	 * @param newObject makes an empty object, which keeps the order of its names
	 * @param newArray  makes an empty array
	 * @param check     checks the memory of the value
	 * @return the value, or why the text gives none
	 * @throws IOException           when the text is no JSON; the message holds a part of the text
	 * @throws NumberFormatException when the JVM cannot keep the exponent of a number
	 */
	static JsonReadResult read(JsonParser parser, Supplier<? extends Map<String, Object>> newObject,
			Supplier<? extends List<Object>> newArray, JsonReadCheck check) throws IOException {
		try {
			JsonToken first = parser.nextToken();
			Object root = first == null ? null : valueAt(first, parser, newObject, newArray, check);
			// A text without a value, and a text with a second value after the first one, are no JSON.
			return first == null || parser.nextToken() != null ? new JsonReadResult.NoJson()
					: new JsonReadResult.Value(root);
		}
		catch (StreamConstraintsException aboveLimit) {
			// The JSON reader of a run has only the limits of the levels and of the digits, and the parser enters a level
			// before it checks the limit of the levels. A request operation does not ask which limit it is.
			boolean tooDeep = parser.getParsingContext().getNestingDepth() > MAX_JSON_DEPTH;
			return tooDeep ? new JsonReadResult.TooManyLevels() : new JsonReadResult.TooManyDigits();
		}
	}

	/**
	 * Reads 1 value with the parser. The method calls itself for each level, and the parser has the limit of the levels.
	 *
	 * @param first     the first token of the value, which the parser has read
	 * @param newObject makes an empty object, which keeps the order of its names
	 * @param newArray  makes an empty array
	 * @param check     checks the memory of the value; its exceptions pass
	 */
	static Object valueAt(JsonToken first, JsonParser parser, Supplier<? extends Map<String, Object>> newObject,
			Supplier<? extends List<Object>> newArray, JsonReadCheck check) throws IOException {
		return switch (first) {
			case START_OBJECT -> {
				Map<String, Object> object = newObject.get();
				check.value(object);
				for (String name = parser.nextFieldName(); name != null; name = parser.nextFieldName()) {
					check.member(name);
					object.put(name, valueAt(parser.nextToken(), parser, newObject, newArray, check));
				}
				yield object;
			}
			case START_ARRAY -> {
				List<Object> array = newArray.get();
				check.value(array);
				for (JsonToken next = parser.nextToken(); next != JsonToken.END_ARRAY; next = parser.nextToken()) {
					check.element(array.size());
					array.add(valueAt(next, parser, newObject, newArray, check));
				}
				yield array;
			}
			case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> numberAt(first, parser, check);
			case VALUE_TRUE -> true;
			case VALUE_FALSE -> false;
			case VALUE_NULL -> null;
			case VALUE_STRING -> textAt(parser, check);
			default -> throw new IllegalStateException("The JSON reader has no value here.");
		};
	}

	private static Number numberAt(JsonToken token, JsonParser parser, JsonReadCheck check) throws IOException {
		Number number = token == JsonToken.VALUE_NUMBER_INT ? parser.getNumberValue() : parser.getDecimalValue();
		check.value(number);
		return number;
	}

	/** The length is known before the copies: the parser reads the text to its end for it, and copies nothing. */
	private static String textAt(JsonParser parser, JsonReadCheck check) throws IOException {
		check.text(parser.getTextLength());
		return parser.getText();
	}

	/** @return the check of an evaluation: the limits of the guard before the copies of a long text */
	static JsonReadCheck checkOf(EvaluationGuard guard) {
		return characters -> {
			if (characters > EvaluationGuard.LONG_TEXT) {
				guard.checkBefore(characters * BYTES_OF_A_COPIED_CHARACTER);
			}
		};
	}

	/** @return {@code true} when the text has more bytes in UTF-8 than the limit */
	static boolean isLargerThan(String text, long maxBytes) {
		// Each character has at least 1 byte, so a longer text is too large without a count.
		if (text.length() > maxBytes) {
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
			if (bytes > maxBytes) {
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

	private Map<String, Object> headerDocument() {
		Map<String, List<String>> valuesByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		List<String> cookiePairs = new ArrayList<>();
		Map<String, Object> cookiesByName = new LinkedHashMap<>();
		response.headers().forEach((name, values) -> {
			guard.check();
			valuesByName.computeIfAbsent(name, _ -> new ArrayList<>()).addAll(values);
			if (SET_COOKIE.equalsIgnoreCase(name)) {
				values.forEach(value -> addCookie(value, cookiePairs, cookiesByName));
			}
		});
		Map<String, Object> document = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		valuesByName.forEach((name, values) -> {
			guard.check();
			String text = String.join(", ", values);
			document.put(name, LINK.equalsIgnoreCase(name) ? linksOf(values, text) : text);
		});
		if (!cookiePairs.isEmpty()) {
			document.put(COOKIES, new Cookies(cookiesByName, String.join("; ", cookiePairs)));
		}
		return document;
	}

	private Links linksOf(List<String> values, String headerText) {
		Links links = new Links(headerText);
		values.forEach(value -> LinkHeaderReader.read(value, links, guard));
		return links;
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

	/** A part of the response as a path reads it. */
	sealed interface Document {

		/**
		 * A JSON document.
		 *
		 * @param root maps, lists, texts, numbers and booleans; {@code null} for the JSON value {@code null}
		 */
		record Json(Object root) implements Document {

			/** No value: the document can hold a credential, and a log line shows a record. */
			@Override
			public String toString() {
				return "Json[]";
			}

		}

		/**
		 * A body without a JSON media type or without correct JSON.
		 *
		 * @param text the body
		 */
		record Text(String text) implements Document {

			/** Only the length: the text can hold a credential, and a log line shows a record. */
			@Override
			public String toString() {
				return "Text[length=" + text.length() + "]";
			}

		}

		/**
		 * A body with a JSON media type above a limit, so that it was not read in full.
		 *
		 * @param limit the limit
		 */
		record AboveLimit(ExceededLimit limit) implements Document {

		}

	}

	/**
	 * Copies a value of the headers.
	 *
	 * @param value a value that a path found in the headers
	 * @return the value with a text in place of each {@link TextAndParts}, also as a part of the value
	 */
	static Object withTexts(Object value) {
		return switch (value) {
			case TextAndParts header -> header.headerText();
			case Map<?, ?> object -> {
				Map<Object, Object> copy = new LinkedHashMap<>();
				object.forEach((name, part) -> copy.put(name, withTexts(part)));
				yield copy;
			}
			case List<?> array -> {
				List<Object> copy = new ArrayList<>(array.size());
				array.forEach(part -> copy.add(withTexts(part)));
				yield copy;
			}
			case null, default -> value;
		};
	}

	/** A value of the headers that is a text, and whose parts a path reads by name as the keys of an object. */
	sealed interface TextAndParts {

		/** @return the text that a path gives when it names no part */
		String headerText();

	}

	/**
	 * The cookies of the headers {@code Set-Cookie}: a path reads them by name as the keys of an object, and as the
	 * text of the header {@code cookies}.
	 */
	static final class Cookies extends LinkedHashMap<String, Object> implements TextAndParts {

		private static final long serialVersionUID = 1L;

		private final String headerText;

		Cookies(Map<String, Object> byName, String headerText) {
			super(byName);
			this.headerText = headerText;
		}

		/** @return the {@code name=value} part of each cookie, with {@code "; "} between them */
		@Override
		public String headerText() {
			return headerText;
		}

		/** Only the number of cookies: a cookie value can be a credential, and a log line shows a map. */
		@Override
		public String toString() {
			return "Cookies[count=" + size() + "]";
		}

	}

	/**
	 * The headers {@code Link}: a path reads the URL of each link by its relation type, which is not case-sensitive, as the
	 * keys of an object, and the headers as 1 text. The JSON text of all headers and the comparison of a filter have the
	 * text, as they have the one of each other header.
	 */
	static final class Links extends TreeMap<String, Object> implements TextAndParts {

		private static final long serialVersionUID = 1L;

		private final String headerText;

		Links(String headerText) {
			super(String.CASE_INSENSITIVE_ORDER);
			this.headerText = headerText;
		}

		/** @return the values of all headers {@code Link}, with {@code ", "} between them */
		@Override
		@JsonValue
		public String headerText() {
			return headerText;
		}

		/** Only the number of the relation types: a URL can hold a credential, and a log line shows a map. */
		@Override
		public String toString() {
			return "Links[count=" + size() + "]";
		}

	}

	/**
	 * Gives a JSON text, for example a body, to the JSON reader, which has no check of its own, and checks the limits of
	 * the evaluation at each part that it gives. A part has some thousand characters, so a large text has some thousand
	 * checks.
	 */
	static final class GuardedReader extends StringReader {

		private final EvaluationGuard guard;

		GuardedReader(String text, EvaluationGuard guard) {
			super(text);
			this.guard = guard;
		}

		@Override
		public int read(char[] buffer, int offset, int length) throws IOException {
			guard.checkNow();
			return super.read(buffer, offset, length);
		}

	}

}
