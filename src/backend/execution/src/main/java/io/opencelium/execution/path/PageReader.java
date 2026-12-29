package io.opencelium.execution.path;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.spi.json.JsonSmartJsonProvider;

import io.opencelium.execution.path.ResponseDocuments.Document;

final class PageReader {

	private static final long MAX_BYTES_OF_A_CHARACTER = 2;

	private static final Configuration CHANGES_OF_A_BODY = Configuration.builder()
		.jsonProvider(new ChangeProvider())
		.build();

	private final PagePaths paths;

	private final ResponseDocuments documents;

	private final EvaluationGuard guard;

	PageReader(PagePaths paths, ResponseDocuments documents, EvaluationGuard guard) {
		this.paths = paths;
		this.documents = documents;
		this.guard = guard;
	}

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
		// Last, because it replaces the page array in the body that the other paths read.
		PageReading.Around around = withTheOtherParts ? around(body) : null;
		return new PageReading.Read(elements.size(), withoutTheBrackets(array.get()), around, total, more, next);
	}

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

	private PageReading.Around around(Object body) {
		// A new object, because the writer finds the place by its identity.
		BigDecimal place = new BigDecimal("0");
		if (paths.items().namesTheFullDocument()) {
			return RunJson.textAround(place, place, guard);
		}
		JsonPath.compile(paths.items().jsonPath()).set(body, place, CHANGES_OF_A_BODY);
		return RunJson.textAround(body, place, guard);
	}

	private static final class ChangeProvider extends JsonSmartJsonProvider {

		@Override
		public void setArrayIndex(Object array, int index, Object newValue) {
			// For the last elements, Jayway gives the negative index of the path, and a list has no such index.
			super.setArrayIndex(array, index < 0 ? length(array) + index : index, newValue);
		}

	}

}
