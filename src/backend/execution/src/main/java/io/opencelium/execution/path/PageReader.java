package io.opencelium.execution.path;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.spi.json.JsonSmartJsonProvider;

import io.opencelium.execution.path.ResponseDocuments.Document;

/**
 * Reads the paths of a pagination in 1 page of a list. All paths read the documents of the caller, so the body has 1
 * parse. The page array leaves the class only as a JSON text, because the JSON values of a page need many times the memory
 * of its text.
 * <p>
 * The class is for 1 thread, which must be the thread of the guard.
 */
final class PageReader {

	/** A character of a Java text has 1 or 2 bytes. */
	private static final long MAX_BYTES_OF_A_CHARACTER = 2;

	private static final Configuration CHANGES_OF_A_BODY = Configuration.builder()
		.jsonProvider(new ChangeProvider())
		.build();

	private final PagePaths paths;

	private final ResponseDocuments documents;

	private final EvaluationGuard guard;

	/**
	 * @param paths     the paths of the pagination
	 * @param documents the body and the headers of the page
	 * @param guard     the limits of the evaluation, of the thread that uses this object
	 */
	PageReader(PagePaths paths, ResponseDocuments documents, EvaluationGuard guard) {
		this.paths = paths;
		this.documents = documents;
		this.guard = guard;
	}

	/**
	 * Reads a page that has a body.
	 *
	 * @param withTheOtherParts {@code true} to get also the JSON text around the page array. The document of the body then
	 *                          has another value at the place of the page array after this call.
	 * @throws PathTimeLimitException   when the time limit ends before the end of the read
	 * @throws PathMemoryLimitException when the memory limit ends before the end of the read
	 */
	PageReading read(boolean withTheOtherParts) {
		return switch (documents.of(PathSource.BODY)) {
			case Document.Text _ -> new PageReading.NoJson();
			case Document.AboveLimit _ -> new PageReading.AboveLimit();
			case Document.Json(Object body) -> read(body, withTheOtherParts);
		};
	}

	private PageReading read(Object body, boolean withTheOtherParts) {
		List<?> elements = switch (valueAt(paths.items())) {
			case null -> List.of();
			case List<?> array -> array;
			case Object value -> List.of(value);
		};
		// Each path reads the full body, so the page array stays in it until here.
		Object total = valueAt(paths.total());
		Object more = valueAt(paths.more());
		Object next = valueAt(paths.next());
		if (elements.isEmpty()) {
			return new PageReading.Read(0, "", null, total, more, next);
		}
		Optional<String> array = RunJson.textOf(elements, guard);
		if (array.isEmpty()) {
			return new PageReading.AboveLimit();
		}
		PageReading.Around around = withTheOtherParts ? around(body) : null;
		return new PageReading.Read(elements.size(), withoutTheBrackets(array.get()), around, total, more, next);
	}

	/** @return the value at the place that the path names; {@code null} without a path and without a value */
	private Object valueAt(InvokerPath path) {
		if (path == null || !(documents.of(path.source()) instanceof Document.Json(Object root)) || root == null) {
			return null;
		}
		Object value = documents.find(path, root);
		return path.source() == PathSource.HEADER ? ResponseDocuments.withTexts(value) : value;
	}

	private String withoutTheBrackets(String array) {
		guard.checkBefore(array.length() * MAX_BYTES_OF_A_CHARACTER);
		return array.substring(1, array.length() - 1);
	}

	/** Puts a number at the place of the page array, because the writer can divide its text at a number. */
	private PageReading.Around around(Object body) {
		// A new object, so it is no number of the body.
		BigDecimal place = new BigDecimal("0");
		if (paths.items().namesTheFullDocument()) {
			return RunJson.textAround(place, place, guard);
		}
		JsonPath.compile(paths.items().jsonPath()).set(body, place, CHANGES_OF_A_BODY);
		return RunJson.textAround(body, place, guard);
	}

	/**
	 * Changes a value of a body. The provider of the evaluations refuses each change, because all paths of a response read
	 * the same body. For the last elements of an array, Jayway gives the negative index of the path, for example -1, also
	 * for a change, and a list has no such index.
	 */
	private static final class ChangeProvider extends JsonSmartJsonProvider {

		@Override
		public void setArrayIndex(Object array, int index, Object newValue) {
			super.setArrayIndex(array, index < 0 ? length(array) + index : index, newValue);
		}

	}

}
