package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;

import io.opencelium.execution.path.ResponseDocuments.Cookies;
import io.opencelium.execution.path.ResponseDocuments.Document;

/**
 * Gives the JSON value that a path finds in 1 received response, in the limits of a run. {@link ResponseDocuments} makes
 * the documents that a path reads, and {@link PathValue} says what each kind of path gives.
 * <p>
 * Jayway evaluates the path, but never a path with a function as a step: for some values, its functions give another
 * value than the path names. It also evaluates no path whose filter has another function than {@code length()}, because
 * these functions can use much more memory than the body has. Such a path gives {@link PathValue.NoResult}, and a path
 * that Jayway cannot evaluate too.
 * The parse of the body and the evaluation of the path each have the full memory limit, and the time limit of the guard
 * counts for both.
 * <p>
 * The class is for 1 thread, which must be the thread of the guard. No exception that it catches is kept, because its
 * message can hold a part of a path or of a value.
 */
final class PathValueReader {

	private static final String ROOT = "$";

	/**
	 * The digits of a number that a body can have. The time to read or to write a longer one grows with the square of the
	 * digits, and no check can stop it.
	 */
	private static final int MAX_DIGITS = 1000;

	/**
	 * A body can have a name or a text of each length, because the size of the body limits them. Equal names of 2 objects
	 * are not 1 shared text: the table for shared names keeps the names of a response after the end of the run, and it
	 * refuses a body in which many names have 1 hash code.
	 */
	private static final JsonFactory JSON = JsonFactory.builder()
		.streamReadConstraints(StreamReadConstraints.builder()
			.maxNestingDepth(ResponseDocuments.MAX_JSON_DEPTH)
			.maxNumberLength(MAX_DIGITS)
			.maxNameLength(Integer.MAX_VALUE)
			.maxStringLength(Integer.MAX_VALUE)
			.build())
		.disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
		.build();

	private final EvaluationGuard guard;

	private final ResponseDocuments documents;

	/**
	 * @param response         the received response
	 * @param maxResponseBytes the largest body with a JSON media type that a path reads, in bytes of its text in UTF-8
	 * @param guard            the limits of the time and of the memory, of the thread that uses this object
	 */
	PathValueReader(ReceivedResponse response, long maxResponseBytes, EvaluationGuard guard) {
		this.guard = guard;
		this.documents = new ResponseDocuments(response, maxResponseBytes, JSON, JsonObject::new, JsonArray::new, guard);
	}

	/**
	 * @param path a path of the invoker format
	 * @return the value, or the reason why the path gives none
	 */
	PathValue value(InvokerPath path) {
		try {
			return switch (measured(() -> documents.of(path.source()))) {
				case Document.Json(Object root) -> measured(() -> valueIn(root, path));
				case Document.Text(String text) when path.jsonPath().equals(ROOT) -> new PathValue.Found(text);
				case Document.Text _ -> new PathValue.NotReadable();
				case Document.AboveLimit(ExceededLimit limit) -> new PathValue.AboveLimit(limit);
			};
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

	private PathValue valueIn(Object root, InvokerPath path) {
		if (path.hasFunctionThatARunRefuses()) {
			return new PathValue.NoResult();
		}
		if (path.isDefinite()) {
			return path.findsNothingIn(root) ? new PathValue.NoPlace() : new PathValue.Found(find(path, root));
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
