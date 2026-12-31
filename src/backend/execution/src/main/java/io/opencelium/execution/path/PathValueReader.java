package io.opencelium.execution.path;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.KeptBody.ParsedBody;
import io.opencelium.execution.path.MemoryBudget.Portion;
import io.opencelium.execution.path.ResponseDocuments.Document;

final class PathValueReader {

	private static final Map<String, List<String>> JSON_MEDIA_TYPE = Map.of("Content-Type",
			List.of("application/json"));

	private final long maxResponseBytes;

	private final EvaluationGuard guard;

	PathValueReader(long maxResponseBytes, EvaluationGuard guard) {
		this.maxResponseBytes = maxResponseBytes;
		this.guard = guard;
	}

	PathValue value(InvokerPath path, ReceivedResponse response) {
		return inTheLimits(() -> valueIn(documentOf(path.source(), response), path));
	}

	PathValue jsonText(InvokerPath path, ReceivedResponse response) {
		return inTheLimits(() -> textIn(documentOf(path.source(), response), path));
	}

	PathValue jsonText(InvokerPath path, KeptBody body, Portion memory) {
		return inTheLimits(() -> read(body, memory, document -> textIn(document, path)));
	}

	ElementTexts elementTexts(InvokerPath path, KeptBody body, Portion memory) {
		throw new UnsupportedOperationException();
	}

	PathValue jsonTextIn(Object json, InvokerPath path) {
		return inTheLimits(() -> {
			// The writer counts characters, and the reader of the body then counts the bytes.
			Optional<String> text = measured(() -> RunJson.textOf(json, maxResponseBytes, guard));
			return text.isEmpty() ? new PathValue.AboveLimit(ExceededLimit.LEVELS)
					: textIn(documentOf(path.source(), responseWith(path.source(), text.get())), path);
		});
	}

	/** Not with the JSON library: it keeps its buffers and does not clear them, and the text can be a credential. */
	PathValue valueInText(String text, InvokerPath path) {
		return inTheLimits(() -> measured(() -> {
			if (ResponseDocuments.isLargerThan(text, maxResponseBytes)) {
				return new PathValue.AboveLimit(ExceededLimit.RESPONSE_SIZE);
			}
			guard.checkNow();
			return valueIn(text, path);
		}));
	}

	PathValue jsonText(Object value) {
		return inTheLimits(() -> textOf(value));
	}

	PathValue bodyText(KeptBody body, Portion memory) {
		return inTheLimits(() -> read(body, memory, this::bodyTextIn));
	}

	List<PathValue> values(InvokerPath path, List<PathValue.JsonText> texts) {
		return texts.stream().map(json -> inTheLimits(() -> valueIn(json, path))).toList();
	}

	Optional<List<JsonType>> types(List<InvokerPath> paths, ReceivedResponse response) {
		// The execution data also gives no value for an empty body, and not an empty text.
		if (response.body().isEmpty()) {
			return Optional.of(Collections.nCopies(paths.size(), JsonType.NULL));
		}
		return inTheLimits(() -> {
			Document body = bodyOf(response);
			return body instanceof Document.AboveLimit ? Optional.empty()
					: Optional.of(paths.stream().map(path -> JsonType.of(valueIn(body, path))).toList());
		}, _ -> Optional.empty());
	}

	ConditionsResult conditions(List<Response> responses, ReceivedResponse response) {
		return ResponsePath.conditionsInARun(responses, response.statusCode(),
				ReadableResponse.inARun(response, maxResponseBytes, guard));
	}

	PageReading page(List<Response> responses, PagePaths paths, ReceivedResponse page, boolean withTheOtherParts) {
		ReadableResponse readable = ReadableResponse.inARun(page, maxResponseBytes, guard);
		return switch (ResponsePath.conditionsInARun(responses, page.statusCode(), readable)) {
			case ConditionsResult.Applies conditions -> new PageReading.ConditionApplies(conditions);
			case ConditionsResult.AboveLimit _ -> new PageReading.AboveLimit();
			case ConditionsResult.DoesNotApply _ when page.body().isEmpty() ->
				new PageReading.Read(0, "", null, null, null, null);
			case ConditionsResult.DoesNotApply _ -> inTheLimits(
					() -> measured(() -> new PageReader(paths, readable.documents(), guard).read(withTheOtherParts)),
					_ -> new PageReading.AboveLimit());
		};
	}

	List<PathValue> valuesIn(InvokerPath path, List<KeptBody> bodies, Portion memory) {
		return bodies.stream()
			.map(body -> inTheLimits(() -> read(body, memory, document -> copyOf(valueIn(document, path)))))
			.toList();
	}

	Document bodyOf(ReceivedResponse response) {
		return documentOf(PathSource.BODY, response);
	}

	Document valueOf(PathValue.JsonText json) {
		return new Document.Json(valueOf(json.text()));
	}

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
			// A path with filters in each other can use the full stack of the thread.
			return aboveLimit.apply(ExceededLimit.MEMORY);
		}
	}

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

	private ReceivedResponse responseWith(PathSource source, String json) {
		return switch (source) {
			case BODY -> ReceivedResponse.withoutStatusCode(JSON_MEDIA_TYPE, json);
			case HEADER -> {
				Object headers = valueOf(json);
				yield measured(() -> ReceivedResponse.withoutStatusCode(headersOf(headers), ""));
			}
		};
	}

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

	/** The caller can change its value, and the next path reads the same JSON value. */
	private PathValue copyOf(PathValue result) {
		return result instanceof PathValue.Found(Object value) ? new PathValue.Found(measured(() -> copyOf(value))) : result;
	}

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
			// No log line: the message can hold a part of the path or of a value.
			return new PathValue.NoResult();
		}
	}

	private Object find(InvokerPath path, Object root) {
		if (root == null) {
			return null;
		}
		Object result = ResponseDocuments.find(path, root, JsonObject::new, guard);
		return path.source() == PathSource.HEADER ? ResponseDocuments.withTexts(result) : result;
	}

	/** For a list of names at the end, Jayway gives 1 object, also an empty one, or {@code null} without an object. */
	private static List<?> listOf(Object result) {
		if (result == null) {
			return List.of();
		}
		return result instanceof List<?> list ? list : List.of(result);
	}

}
