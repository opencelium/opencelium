package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.KeptBody.ParsedBody;
import io.opencelium.execution.path.MemoryBudget.Portion;
import io.opencelium.execution.path.ResponseDocuments.Cookies;
import io.opencelium.execution.path.ResponseDocuments.Document;

/**
 * Gives the JSON value that a path finds in a received response, or the JSON text of that value, in the limits of a run.
 * It also gives the value that a path finds in such a text, and it reads a JSON value that is no response, for example
 * the body of a request, in the same way. For a value that is only a text, it reads and writes no JSON. A
 * {@link KeptBody} needs no new parse while its JSON value is in the memory budget. For the error conditions of a
 * response, it gives the limits of the run to the rules of {@link ResponsePath}, and for a page of a list also to
 * {@link PageReader}.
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
		return inTheLimits(() -> valueIn(documentOf(path.source(), response), path));
	}

	/**
	 * @param path     a path of the invoker format
	 * @param response the received response
	 * @return the JSON text of the value, or the reason why the path gives none
	 */
	PathValue jsonText(InvokerPath path, ReceivedResponse response) {
		return inTheLimits(() -> textIn(documentOf(path.source(), response), path));
	}

	/**
	 * @param path   a path of the invoker format; its source has no meaning here
	 * @param body   the kept body
	 * @param memory the memory of the evaluation, from which the JSON value of the body gets its part; {@code null} when the
	 *               JSON value cannot stay
	 * @return the JSON text of the value, or the reason why the path gives none
	 */
	PathValue jsonText(InvokerPath path, KeptBody body, Portion memory) {
		return inTheLimits(() -> read(body, memory, document -> textIn(document, path)));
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
					: textIn(documentOf(path.source(), responseWith(path.source(), text.get())), path);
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
	 * @param body   the kept body
	 * @param memory as in {@link #jsonText(InvokerPath, KeptBody, Portion)}
	 * @return the JSON text of the full body, or the reason why no path reads a part of the body
	 */
	PathValue bodyText(KeptBody body, Portion memory) {
		return inTheLimits(() -> read(body, memory, this::bodyTextIn));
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

	/**
	 * @param responses the responses of an operation of an invoker, each with its error conditions
	 * @param response  the received response
	 * @return what the error conditions for the status code of the response tell
	 */
	ConditionsResult conditions(List<Response> responses, ReceivedResponse response) {
		return ResponsePath.conditionsInARun(responses, response.statusCode(),
				ReadableResponse.inARun(response, maxResponseBytes, guard));
	}

	/**
	 * Reads a page of a list with 1 parse of its body. The error conditions come first, because they tell more about the
	 * cause than the format of the body.
	 *
	 * @param responses         the responses of the operation, each with its error conditions
	 * @param paths             the paths of the pagination
	 * @param page              the received response
	 * @param withTheOtherParts {@code true} to get also the JSON text around the page array
	 * @return the values of the paths, or the reason why there are none
	 */
	PageReading page(List<Response> responses, PagePaths paths, ReceivedResponse page, boolean withTheOtherParts) {
		ReadableResponse readable = ReadableResponse.inARun(page, maxResponseBytes, guard);
		return switch (ResponsePath.conditionsInARun(responses, page.statusCode(), readable)) {
			case ConditionsResult.Applies conditions -> new PageReading.ConditionApplies(conditions);
			case ConditionsResult.AboveLimit _ -> new PageReading.AboveLimit();
			// No body has no format, so the media type of the page is not important.
			case ConditionsResult.DoesNotApply _ when page.body().isEmpty() ->
				new PageReading.Read(0, "", null, null, null);
			case ConditionsResult.DoesNotApply _ -> inTheLimits(
					() -> measured(() -> new PageReader(paths, readable.documents(), guard).read(withTheOtherParts)),
					_ -> new PageReading.AboveLimit());
		};
	}

	/**
	 * @param path   a path of the invoker format; its source has no meaning here
	 * @param bodies the kept bodies
	 * @param memory as in {@link #jsonText(InvokerPath, KeptBody, Portion)}
	 * @return the value that the path finds in each body, in new objects and arrays, or the reason why it gives none. The
	 *         limits of the guard are for all of them together, as in {@link #values}.
	 */
	List<PathValue> valuesIn(InvokerPath path, List<KeptBody> bodies, Portion memory) {
		return bodies.stream()
			.map(body -> inTheLimits(() -> read(body, memory, document -> copyOf(valueIn(document, path)))))
			.toList();
	}

	/**
	 * Parses the body of a response in the limits of the guard.
	 *
	 * @throws PathTimeLimitException   when the time limit ends during the parse
	 * @throws PathMemoryLimitException when the memory limit ends during the parse, and without a measure of the memory
	 */
	Document bodyOf(ReceivedResponse response) {
		return documentOf(PathSource.BODY, response);
	}

	/** Parses a JSON text that a run keeps, in the limits of the guard, as {@link #bodyOf} does with a body. */
	Document valueOf(PathValue.JsonText json) {
		return new Document.Json(valueOf(json.text()));
	}

	/**
	 * Reads the JSON value of a kept body, and parses the body only when it has no JSON value now. The parse counts in each
	 * case. When the evaluation has memory for it, the JSON value stays for the next paths.
	 */
	private PathValue read(KeptBody body, Portion memory, Function<Document, PathValue> path) {
		Optional<ParsedBody> parsedBefore = body.use(maxResponseBytes);
		if (parsedBefore.isPresent()) {
			try {
				guard.countParse(parsedBefore.get().bytes());
				return path.apply(parsedBefore.get().document());
			}
			finally {
				body.release();
			}
		}
		long before = guard.allocatedBytes();
		Document document = body.parse(this);
		if (memory != null) {
			body.keep(new ParsedBody(document, guard.allocatedBytes() - before, maxResponseBytes), memory);
		}
		return path.apply(document);
	}

	private PathValue inTheLimits(Supplier<PathValue> evaluation) {
		return inTheLimits(evaluation, PathValue.AboveLimit::new);
	}

	/** @param aboveLimit gives the result of an evaluation that a limit ended */
	private static <T> T inTheLimits(Supplier<T> evaluation, Function<ExceededLimit, T> aboveLimit) {
		try {
			return evaluation.get();
		}
		catch (PathTimeLimitException timeEnded) {
			return aboveLimit.apply(ExceededLimit.TIME);
		}
		catch (PathComparisonLimitException valueTooLarge) {
			return aboveLimit.apply(ExceededLimit.COMPARISON);
		}
		catch (PathSizeLimitException textTooLarge) {
			return aboveLimit.apply(ExceededLimit.RESPONSE_SIZE);
		}
		catch (PathMemoryLimitException | StackOverflowError memoryEnded) {
			// The stack is memory of the thread too. A path with filters in each other can use all of it.
			return aboveLimit.apply(ExceededLimit.MEMORY);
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

	private PathValue textIn(Document document, InvokerPath path) {
		PathValue result = valueIn(document, path);
		return result instanceof PathValue.Found(Object value) ? textOf(value) : result;
	}

	private PathValue bodyTextIn(Document body) {
		return switch (body) {
			case Document.Json(Object root) -> textOf(root);
			case Document.Text _ -> new PathValue.NotReadable();
			case Document.AboveLimit(ExceededLimit limit) -> new PathValue.AboveLimit(limit);
		};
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

	/** Copies a value, because the caller can change it, and the next path reads the same JSON value. */
	private PathValue copyOf(PathValue result) {
		return result instanceof PathValue.Found(Object value) ? new PathValue.Found(measured(() -> copyOf(value))) : result;
	}

	/** The method calls itself for each level, and a JSON value has a limit of the levels. */
	private Object copyOf(Object value) {
		guard.check();
		return switch (value) {
			case Map<?, ?> object -> {
				JsonObject copy = new JsonObject();
				object.forEach((name, part) -> copy.put((String) name, copyOf(part)));
				yield copy;
			}
			case List<?> array -> {
				JsonArray copy = new JsonArray();
				array.forEach(part -> copy.add(copyOf(part)));
				yield copy;
			}
			case null, default -> value;
		};
	}

	private PathValue valueIn(Document document, InvokerPath path) {
		return switch (document) {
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
