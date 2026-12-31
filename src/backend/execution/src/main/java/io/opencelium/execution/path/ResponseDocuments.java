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

final class ResponseDocuments {

	static final int MAX_JSON_DEPTH = 1000;

	/**
	 * The JSON reader copies the parts of a long text into a builder, which can have 1 byte for each character first
	 * and then 2, and from there into the text.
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

	Object find(InvokerPath path, Object root) {
		return find(path, root, newObject, guard);
	}

	/** {@code root} must not be {@code null}, because Jayway evaluates no {@code null}. */
	static Object find(InvokerPath path, Object root, Supplier<? extends Map<String, Object>> newObject,
			EvaluationGuard guard) {
		return find(path, root, root, newObject, guard);
	}

	/** The path starts at {@code at}, and {@code $} in one of its filters names {@code root}. */
	static Object find(InvokerPath path, Object at, Object root, Supplier<? extends Map<String, Object>> newObject,
			EvaluationGuard guard) {
		guard.checkNow();
		// With SUPPRESS_EXCEPTIONS, Jayway still throws for a function or a filter that cannot use its value, for
		// example for a filter on a text.
		Configuration walk = Configuration.builder()
			.jsonProvider(new GuardedJsonProvider(newObject, guard, new ComparedValues(path, guard)))
			.options(Option.SUPPRESS_EXCEPTIONS)
			.build();
		// No filter compares the result, so Jayway must not give it to the provider as a compared value.
		Object result = PathCompiler.compile(path.jsonPath()).evaluate(at, root, walk).getValue(false);
		// The walk checks the limits only at each 256th access, so this check is for its end.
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
			// The text is no JSON, or the JVM cannot keep the exponent of a number. The exception is not kept: its
			// message holds a part of the body.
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

	static JsonReadResult read(JsonParser parser, Supplier<? extends Map<String, Object>> newObject,
			Supplier<? extends List<Object>> newArray, JsonReadCheck check) throws IOException {
		try {
			JsonToken first = parser.nextToken();
			Object root = first == null ? null : valueAt(first, parser, newObject, newArray, check);
			return first == null || parser.nextToken() != null ? new JsonReadResult.NoJson()
					: new JsonReadResult.Value(root);
		}
		catch (StreamConstraintsException aboveLimit) {
			// The parser enters a level before it checks the limit of the levels. The JSON reader of a run has only 1
			// other limit, the one of the digits, and a request does not ask which limit it is.
			boolean tooDeep = parser.getParsingContext().getNestingDepth() > MAX_JSON_DEPTH;
			return tooDeep ? new JsonReadResult.TooManyLevels() : new JsonReadResult.TooManyDigits();
		}
	}

	/** The method calls itself for each level, so {@code parser} must have a limit of the levels. */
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

	private static String textAt(JsonParser parser, JsonReadCheck check) throws IOException {
		// Before getText(), which makes the large copies: until then, the parser has only the parts of the text.
		check.text(parser.getTextLength());
		return parser.getText();
	}

	static JsonReadCheck checkOf(EvaluationGuard guard) {
		return characters -> {
			if (characters > EvaluationGuard.LONG_TEXT) {
				guard.checkBefore(characters * BYTES_OF_A_COPIED_CHARACTER);
			}
		};
	}

	static boolean isLargerThan(String text, long maxBytes) {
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

	private static void addCookie(String setCookie, List<String> pairs, Map<String, Object> byName) {
		int end = setCookie.indexOf(';');
		String pair = (end < 0 ? setCookie : setCookie.substring(0, end)).trim();
		int equals = pair.indexOf('=');
		if (equals > 0) {
			pairs.add(pair);
			byName.put(pair.substring(0, equals).trim(), pair.substring(equals + 1).trim());
		}
	}

	sealed interface Document {

		record Json(Object root) implements Document {

			/** Without the value: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Json[]";
			}

		}

		record Text(String text) implements Document {

			/** Only the length: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Text[length=" + text.length() + "]";
			}

		}

		record AboveLimit(ExceededLimit limit) implements Document {

		}

	}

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

	sealed interface TextAndParts {

		String headerText();

	}

	static final class Cookies extends LinkedHashMap<String, Object> implements TextAndParts {

		private static final long serialVersionUID = 1L;

		private final String headerText;

		Cookies(Map<String, Object> byName, String headerText) {
			super(byName);
			this.headerText = headerText;
		}

		@Override
		public String headerText() {
			return headerText;
		}

		/** Only the number: the value of a cookie can be a credential. */
		@Override
		public String toString() {
			return "Cookies[count=" + size() + "]";
		}

	}

	static final class Links extends TreeMap<String, Object> implements TextAndParts {

		private static final long serialVersionUID = 1L;

		private final String headerText;

		Links(String headerText) {
			super(String.CASE_INSENSITIVE_ORDER);
			this.headerText = headerText;
		}

		@Override
		@JsonValue
		public String headerText() {
			return headerText;
		}

		/** Only the number: a URL can hold a credential. */
		@Override
		public String toString() {
			return "Links[count=" + size() + "]";
		}

	}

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
