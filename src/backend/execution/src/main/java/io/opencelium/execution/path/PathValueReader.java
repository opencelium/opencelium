package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.execution.path.ResponseDocuments.Cookies;
import io.opencelium.execution.path.ResponseDocuments.Document;

/**
 * Gives the JSON value that a path finds in a received response, or the JSON text of that value, in the limits of a run.
 * It also gives the value that a path finds in such a text, and it reads a JSON value that is no response, for example
 * the body of a request, in the same way. For a value that is only a text, it reads and writes no JSON.
 * {@link ResponseDocuments} makes the documents that a path reads, {@link RunJson} writes and reads the texts, and
 * {@link PathValue} says what each kind of path gives.
 * <p>
 * Jayway evaluates the path, but never a path with a function as a step: for some values, its functions give another
 * value than the path names. It also evaluates no path whose filter has another function than {@code length()}, because
 * these functions can use much more memory than the body has. Such a path gives {@link PathValue.NoResult}, and a path
 * that Jayway cannot evaluate too.
 * The time limit and the memory limit of the guard are for the parse of the body, the evaluation of the path and the JSON
 * text of the value together.
 * <p>
 * The class is for 1 thread, which must be the thread of the guard. No exception that it catches is kept, because its
 * message can hold a part of a path or of a value.
 */
final class PathValueReader {

	/** The header of a JSON value that a path reads as the body of a response. */
	private static final Map<String, List<String>> JSON_MEDIA_TYPE = Map.of("Content-Type",
			List.of("application/json"));

	private final long maxResponseBytes;

	private final EvaluationGuard guard;

	/**
	 * @param maxResponseBytes the largest body with a JSON media type that a path reads, in bytes of its text in UTF-8
	 * @param guard            the limits of the time and of the memory, of the thread that uses this object
	 */
	PathValueReader(long maxResponseBytes, EvaluationGuard guard) {
		this.maxResponseBytes = maxResponseBytes;
		this.guard = guard;
	}

	/**
	 * @param path     a path of the invoker format
	 * @param response the received response
	 * @return the value, or the reason why the path gives none
	 */
	PathValue value(InvokerPath path, ReceivedResponse response) {
		return inTheLimits(() -> valueIn(response, path));
	}

	/**
	 * @param path     a path of the invoker format
	 * @param response the received response
	 * @return the JSON text of the value, or the reason why the path gives none
	 */
	PathValue jsonText(InvokerPath path, ReceivedResponse response) {
		return inTheLimits(() -> textIn(response, path));
	}

	/**
	 * Reads a JSON value as the body of a response with a JSON media type, or as the headers of a response. So the value
	 * has the limits and the rules of a response, and the path never reads an object of the caller.
	 *
	 * @param json a JSON value; for a path of the headers, an object with the text of each header
	 * @param path a path of the invoker format
	 * @return the JSON text of the value that the path finds, or the reason why the path gives none
	 */
	PathValue jsonTextIn(Object json, InvokerPath path) {
		return inTheLimits(() -> {
			// Each character has at least 1 byte, so the writer stops at the limit of the bytes or after it. The reader of
			// the body then counts the bytes.
			Optional<String> text = measured(() -> RunJson.textOf(json, maxResponseBytes, guard));
			return text.isEmpty() ? new PathValue.AboveLimit(ExceededLimit.LEVELS)
					: textIn(responseWith(path.source(), text.get()), path);
		});
	}

	/**
	 * Evaluates a path in a value that is a text. The JSON library does not get the text, because it does not clear its
	 * buffers.
	 *
	 * @param text the value, whose size is the one of its bytes in UTF-8
	 * @param path a path of the invoker format; its source has no meaning here
	 * @return the value that the path finds, or the reason why the path gives none
	 */
	PathValue valueInText(String text, InvokerPath path) {
		return inTheLimits(() -> measured(() -> {
			if (ResponseDocuments.isLargerThan(text, maxResponseBytes)) {
				return new PathValue.AboveLimit(ExceededLimit.RESPONSE_SIZE);
			}
			guard.checkNow();
			return valueIn(text, path);
		}));
	}

	/**
	 * @param value a JSON value
	 * @return its JSON text, or the limit that the text went above
	 */
	PathValue jsonText(Object value) {
		return inTheLimits(() -> textOf(value));
	}

	/**
	 * @param response the received response
	 * @return the JSON text of the full body, or the reason why no path reads a part of the body
	 */
	PathValue bodyText(ReceivedResponse response) {
		return inTheLimits(() -> switch (documentOf(PathSource.BODY, response)) {
			case Document.Json(Object root) -> textOf(root);
			case Document.Text _ -> new PathValue.NotReadable();
			case Document.AboveLimit(ExceededLimit limit) -> new PathValue.AboveLimit(limit);
		});
	}

	/**
	 * @param path  a path of the invoker format; its source has no meaning here
	 * @param texts JSON texts of {@link #jsonText}, of {@link #jsonTextIn} or of {@link #bodyText}
	 * @return the value that the path finds in each text, or the reason why it gives none, in the order of the texts. The
	 *         limits of the guard are for all of them together: after the end of the time or of the memory, each next text
	 *         gives that limit.
	 */
	List<PathValue> values(InvokerPath path, List<PathValue.JsonText> texts) {
		return texts.stream().map(json -> inTheLimits(() -> valueIn(json, path))).toList();
	}

	private PathValue inTheLimits(Supplier<PathValue> evaluation) {
		try {
			return evaluation.get();
		}
		catch (PathTimeLimitException timeEnded) {
			return new PathValue.AboveLimit(ExceededLimit.TIME);
		}
		catch (PathComparisonLimitException valueTooLarge) {
			return new PathValue.AboveLimit(ExceededLimit.COMPARISON);
		}
		catch (PathSizeLimitException textTooLarge) {
			return new PathValue.AboveLimit(ExceededLimit.RESPONSE_SIZE);
		}
		catch (PathMemoryLimitException | StackOverflowError memoryEnded) {
			// The stack is memory of the thread too. A path with filters in each other can use all of it.
			return new PathValue.AboveLimit(ExceededLimit.MEMORY);
		}
	}

	/** Does 1 part of the evaluation, but only when the memory of the thread can be measured. */
	private <T> T measured(Supplier<T> part) {
		if (!guard.startPath()) {
			throw new PathMemoryLimitException();
		}
		try {
			return part.get();
		}
		finally {
			guard.endPath();
		}
	}

	private PathValue textIn(ReceivedResponse response, InvokerPath path) {
		PathValue result = valueIn(response, path);
		return result instanceof PathValue.Found(Object value) ? textOf(value) : result;
	}

	/** @param json the JSON text of the part that a path with the source reads */
	private ReceivedResponse responseWith(PathSource source, String json) {
		return switch (source) {
			case BODY -> ReceivedResponse.withoutStatusCode(JSON_MEDIA_TYPE, json);
			case HEADER -> {
				Object headers = valueOf(json);
				yield measured(() -> ReceivedResponse.withoutStatusCode(headersOf(headers), ""));
			}
		};
	}

	/** @param json an object with the text of each header */
	private Map<String, List<String>> headersOf(Object json) {
		Map<String, List<String>> headers = new LinkedHashMap<>();
		((Map<?, ?>) json).forEach((name, text) -> {
			guard.check();
			headers.put((String) name, List.of((String) text));
		});
		return headers;
	}

	private Object valueOf(String json) {
		return measured(() -> RunJson.valueOf(json, guard));
	}

	private PathValue textOf(Object value) {
		return measured(() -> RunJson.textOf(value, guard)).<PathValue>map(PathValue.JsonText::new)
			.orElseGet(() -> new PathValue.AboveLimit(ExceededLimit.LEVELS));
	}

	private Document documentOf(PathSource source, ReceivedResponse response) {
		return measured(() -> new ResponseDocuments(response, maxResponseBytes, RunJson.BODIES, JsonObject::new,
				JsonArray::new, guard).of(source));
	}

	private PathValue valueIn(ReceivedResponse response, InvokerPath path) {
		return switch (documentOf(path.source(), response)) {
			case Document.Json(Object root) -> measured(() -> valueIn(root, path));
			case Document.Text(String text) when path.namesTheFullDocument() -> new PathValue.Found(text);
			case Document.Text _ -> new PathValue.NotReadable();
			case Document.AboveLimit(ExceededLimit limit) -> new PathValue.AboveLimit(limit);
		};
	}

	private PathValue valueIn(PathValue.JsonText json, InvokerPath path) {
		Object root = valueOf(json.text());
		return path.namesTheFullDocument() ? new PathValue.Found(root) : measured(() -> valueIn(root, path));
	}

	private PathValue valueIn(Object root, InvokerPath path) {
		if (path.hasFunctionThatARunRefuses()) {
			return new PathValue.NoResult();
		}
		if (path.isDefinite()) {
			return path.findsNothingIn(root) ? new PathValue.NoPlace()
					: new PathValue.Found(find(path, root));
		}
		try {
			return new PathValue.Found(listOf(find(path, root)));
		}
		catch (PathTimeLimitException | PathMemoryLimitException | PathComparisonLimitException limitEnded) {
			throw limitEnded;
		}
		catch (RuntimeException failure) {
			return new PathValue.NoResult();
		}
	}

	/** @return the result of Jayway as a JSON value; {@code null} when it finds nothing and in a JSON {@code null} */
	private Object find(InvokerPath path, Object root) {
		if (root == null) {
			return null;
		}
		Object result = ResponseDocuments.find(path, root, JsonObject::new, guard);
		// Each other result has only the values of the body, which are JSON values.
		return path.source() == PathSource.HEADER ? withCookiesAsText(result) : result;
	}

	/** For a list of names at the end of the path, Jayway gives 1 object, or {@code null} when it finds none. */
	private static List<?> listOf(Object result) {
		if (result == null) {
			return List.of();
		}
		return result instanceof List<?> list ? list : List.of(result);
	}

	/** Copies a value of the headers. The cookies are the text of their header, also as a part of the value. */
	private static Object withCookiesAsText(Object value) {
		return switch (value) {
			case Cookies cookies -> cookies.headerText();
			case Map<?, ?> object -> {
				Map<Object, Object> copy = new LinkedHashMap<>();
				object.forEach((name, part) -> copy.put(name, withCookiesAsText(part)));
				yield copy;
			}
			case List<?> array -> {
				List<Object> copy = new ArrayList<>(array.size());
				array.forEach(part -> copy.add(withCookiesAsText(part)));
				yield copy;
			}
			case null, default -> value;
		};
	}

}
