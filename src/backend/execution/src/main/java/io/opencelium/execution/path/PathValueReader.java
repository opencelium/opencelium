package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import io.opencelium.execution.path.ResponseDocuments.Cookies;
import io.opencelium.execution.path.ResponseDocuments.Document;

/**
 * Gives the JSON value that a path finds in a received response, or the JSON text of that value, in the limits of a run.
 * It also gives the value of such a text again. {@link ResponseDocuments} makes the documents that a path reads,
 * {@link RunJson} writes and reads the texts, and {@link PathValue} says what each kind of path gives.
 * <p>
 * Jayway evaluates the path, but never a path with a function as a step: for some values, its functions give another
 * value than the path names. It also evaluates no path whose filter has another function than {@code length()}, because
 * these functions can use much more memory than the body has. Such a path gives {@link PathValue.NoResult}, and a path
 * that Jayway cannot evaluate too.
 * The parse of the body, the evaluation of the path and the JSON text of the value each have the full memory limit, and
 * the time limit of the guard counts for all of them.
 * <p>
 * The class is for 1 thread, which must be the thread of the guard. No exception that it catches is kept, because its
 * message can hold a part of a path or of a value.
 */
final class PathValueReader {

	private static final String ROOT = "$";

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
		return inTheLimits(() -> {
			PathValue result = valueIn(response, path);
			return result instanceof PathValue.Found(Object value)
					? new PathValue.JsonText(measured(() -> RunJson.textOf(value, guard))) : result;
		});
	}

	/**
	 * @param json a JSON text of {@link #jsonText}
	 * @return the value of the text, or the limit that its read went above
	 */
	PathValue value(PathValue.JsonText json) {
		return inTheLimits(() -> new PathValue.Found(
				measured(() -> RunJson.valueOf(new ResponseDocuments.GuardedReader(json.text(), guard)))));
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
		catch (PathMemoryLimitException | StackOverflowError memoryEnded) {
			// The stack is memory of the thread too. A path with filters in each other can use all of it.
			return new PathValue.AboveLimit(ExceededLimit.MEMORY);
		}
	}

	/** Does 1 part of the evaluation with its own measure of the memory. */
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

	private PathValue valueIn(ReceivedResponse response, InvokerPath path) {
		ResponseDocuments documents = new ResponseDocuments(response, maxResponseBytes, RunJson.BODIES, JsonObject::new,
				JsonArray::new, guard);
		return switch (measured(() -> documents.of(path.source()))) {
			case Document.Json(Object root) -> measured(() -> valueIn(root, path, documents));
			case Document.Text(String text) when path.jsonPath().equals(ROOT) -> new PathValue.Found(text);
			case Document.Text _ -> new PathValue.NotReadable();
			case Document.AboveLimit(ExceededLimit limit) -> new PathValue.AboveLimit(limit);
		};
	}

	private static PathValue valueIn(Object root, InvokerPath path, ResponseDocuments documents) {
		if (path.hasFunctionThatARunRefuses()) {
			return new PathValue.NoResult();
		}
		if (path.isDefinite()) {
			return path.findsNothingIn(root) ? new PathValue.NoPlace()
					: new PathValue.Found(find(path, root, documents));
		}
		try {
			return new PathValue.Found(listOf(find(path, root, documents)));
		}
		catch (PathTimeLimitException | PathMemoryLimitException | PathComparisonLimitException limitEnded) {
			throw limitEnded;
		}
		catch (RuntimeException failure) {
			return new PathValue.NoResult();
		}
	}

	/** @return the result of Jayway as a JSON value; {@code null} when it finds nothing and in a JSON {@code null} */
	private static Object find(InvokerPath path, Object root, ResponseDocuments documents) {
		if (root == null) {
			return null;
		}
		Object result = documents.find(path, root);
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
