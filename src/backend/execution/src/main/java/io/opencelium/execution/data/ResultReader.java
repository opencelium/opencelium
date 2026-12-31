package io.opencelium.execution.data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachElement;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.SecretVariable;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.ElementTexts;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

final class ResultReader {

	static final String FULL_VALUE = "$";

	private static final JsonText NULL = new JsonText("null");

	private static final JsonText EMPTY_TEXT = new JsonText("\"\"");

	private static final ReceivedResponse NO_MESSAGE = ReceivedResponse.withoutStatusCode(Map.of(), "");

	private static final Map<String, List<String>> JSON = Map.of("Content-Type", List.of("application/json"));

	private static final KeptResult NOT_EXECUTED = new None(MissingReason.NOT_EXECUTED);

	private static final KeptResult NO_PART = new None(MissingReason.NO_PART);

	private static final KeptResult NO_VARIABLE = new None(MissingReason.NO_VARIABLE);

	private static final KeptResult SECRET_PART = new SecretPart();

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	ResultReader(EvaluationThreads evaluations, PathLimits limits) {
		this.evaluations = evaluations;
		this.limits = limits;
	}

	Map<DataKey, KeptResult> read(Map<DataKey, NodeData> reads, NodeRequest request,
			Optional<ReceivedResponse> response, boolean failed) {
		Map<DataKey, KeptResult> results = new HashMap<>();
		try (KeptBody body = evaluations.keep(response.orElse(NO_MESSAGE))) {
			reads.forEach((key, data) -> results.put(key,
					read(data, key.byElement(), request, response, body, failed)));
		}
		return results;
	}

	Map<DataKey, KeptResult> read(Map<DataKey, StartData> reads, Optional<WebhookRequest> webhook) {
		Map<DataKey, KeptResult> results = new HashMap<>();
		ReceivedResponse message = webhook
			.map(request -> ReceivedResponse.withoutStatusCode(request.headers(), request.body()))
			.orElse(NO_MESSAGE);
		try (KeptBody body = evaluations.keep(message)) {
			reads.forEach((key, data) -> results.put(key,
					webhook.map(request -> partOf(request, data, key.byElement(), message, body)).orElse(NO_PART)));
		}
		return results;
	}

	Map<DataKey, KeptResult> read(Map<DataKey, ScriptResult> reads, String result) {
		Map<DataKey, KeptResult> results = new HashMap<>();
		ReceivedResponse message = ReceivedResponse.withoutStatusCode(JSON, result);
		try (KeptBody body = evaluations.keep(message)) {
			reads.forEach((key, script) -> results.put(key, bodyOf(message, body, script.path(), key.byElement())));
		}
		return results;
	}

	private KeptResult read(NodeData data, boolean byElement, NodeRequest request,
			Optional<ReceivedResponse> response, KeptBody body, boolean failed) {
		ReferencePath path = data.path();
		return switch (data.part()) {
			case REQUEST_PATH -> partOf(request.path(), PathSource.BODY, path, byElement);
			case REQUEST_QUERY -> partOf(request.query(), PathSource.BODY, path, byElement);
			case REQUEST_HEADER -> partOf(request.header(), PathSource.HEADER, path, byElement);
			case REQUEST_BODY -> partOf(request.body(), PathSource.BODY, path, byElement);
			case RESPONSE_STATUS -> response.map(ResultReader::statusOf).orElse(NOT_EXECUTED);
			case RESPONSE_HEADER -> response.map(received -> headerOf(received, path)).orElse(NOT_EXECUTED);
			case RESPONSE_BODY ->
				response.map(received -> bodyOf(received, body, path, byElement)).orElse(NOT_EXECUTED);
			case FAILED -> new Single(new JsonText(Boolean.toString(failed)));
		};
	}

	KeptResult read(GlobalParam param, boolean byElement, Map<String, ?> globalVariables,
			Map<String, Supplier<String>> secretVariables) {
		if (secretVariables.containsKey(param.name())) {
			return new SecretVariable(secretVariables.get(param.name()));
		}
		if (!globalVariables.containsKey(param.name())) {
			return NO_VARIABLE;
		}
		Object value = globalVariables.get(param.name());
		return byElement ? elementsInJson(value, param.path()) : valueInJson(value, PathSource.BODY, param.path());
	}

	/** 1 value for each element of the list that the path names, so that the run need not keep the full list. */
	KeptResult elementsIn(KeptBody body, String jsonPath) {
		return pathOf(PathSource.BODY, jsonPath)
			.map(path -> keptOf(evaluations.elementTexts(path, body, limits)))
			// Not NoPlace: it gives 0 elements, and a path that is too long gives no list.
			.orElseGet(() -> new None(MissingReason.NO_PLACE));
	}

	private static KeptResult keptOf(ElementTexts elements) {
		return switch (elements) {
			case ElementTexts.OfEachElement(List<PathValue> values) -> new EachElement(values);
			case ElementTexts.NoResult _ -> new Single(new PathValue.NoResult());
			case ElementTexts.NotReadable _ -> new Single(new PathValue.NotReadable());
			case ElementTexts.AboveLimit(ExceededLimit limit) -> new Single(new PathValue.AboveLimit(limit));
		};
	}

	private KeptResult elementsInJson(Object json, ReferencePath path) {
		PathValue text = evaluations.jsonText(json, limits);
		if (!(text instanceof JsonText value)) {
			return new Single(text);
		}
		try (KeptBody body = evaluations.keep(value)) {
			return elementsIn(body, path.text());
		}
	}

	/** No JSON text of the plaintext: the JSON library keeps its buffers for each thread and does not clear them. */
	PathValue valueInPlaintext(Supplier<String> plaintext, Optional<InvokerPath> fullPath) {
		String text = textOf(plaintext);
		return fullPath.map(path -> evaluations.valueInText(text, path, limits)).orElseGet(PathValue.NoPlace::new);
	}

	static Optional<ReferencePath> pathInTheText(WorkflowReference reference, KeptResult kept) {
		return switch (reference) {
			case GlobalParam param when kept instanceof SecretVariable -> Optional.of(param.path());
			case RoundElement element -> Optional.of(element.path());
			default -> DataKey.pathWithARound(reference).map(ReferencePath::fromDefinitePart);
		};
	}

	/** Empty when it is too long: the number of a round can have more digits than the check of a reference counted. */
	static Optional<InvokerPath> pathOf(PathSource source, String jsonPath) {
		try {
			return Optional.of(new InvokerPath(source, jsonPath));
		}
		catch (IllegalArgumentException tooLong) {
			return Optional.empty();
		}
	}

	private KeptResult partOf(RequestPart part, PathSource source, ReferencePath path, boolean byElement) {
		return switch (part) {
			case RequestPart.None _ -> NO_PART;
			case RequestPart.Content(Object value) ->
				byElement ? elementsInJson(value, path) : valueInJson(value, source, path);
			case RequestPart.Secret _ -> SECRET_PART;
		};
	}

	private KeptResult partOf(WebhookRequest webhook, StartData data, boolean byElement, ReceivedResponse message,
			KeptBody body) {
		ReferencePath path = data.path();
		return switch (data.part()) {
			case QUERY -> byElement ? elementsInJson(webhook.query(), path)
					: valueInJson(webhook.query(), PathSource.BODY, path);
			case HEADER -> headerOf(message, path);
			case BODY -> bodyOf(message, body, path, byElement);
		};
	}

	private static String textOf(Supplier<String> plaintext) {
		String text;
		try {
			text = plaintext.get();
		}
		catch (RuntimeException failure) {
			// No message and no cause: the text of the exception can hold the plaintext.
			throw new IllegalStateException("The operation for the plaintext of a secret global variable failed with an"
					+ " exception of the class " + failure.getClass().getName() + ".");
		}
		if (text == null) {
			throw new IllegalStateException("The operation for the plaintext of a secret global variable gave no text.");
		}
		return text;
	}

	private static KeptResult statusOf(ReceivedResponse response) {
		return new Single(new JsonText(Integer.toString(response.statusCode())));
	}

	private KeptResult headerOf(ReceivedResponse response, ReferencePath path) {
		return new Single(pathOf(PathSource.HEADER, withAnyRound(path))
			.map(found -> evaluations.jsonText(found, response, limits))
			.orElseGet(PathValue.NoPlace::new));
	}

	private KeptResult bodyOf(ReceivedResponse response, KeptBody body, ReferencePath path, boolean byElement) {
		if (response.body().isEmpty()) {
			return NO_PART;
		}
		if (byElement) {
			return elementsIn(body, path.text());
		}
		if (!hasARound(path)) {
			return new Single(valueInBody(body, path));
		}
		ReferencePath definitePart = path.definitePart();
		// Not the path $ for the full body: it gives a body that is no JSON as a text, but a path with a round cannot
		// read such a body.
		return forEachRound(definitePart,
				isFullValue(definitePart) ? evaluations.bodyText(body, limits) : valueInBody(body, definitePart));
	}

	private PathValue valueInBody(KeptBody body, ReferencePath path) {
		return pathOf(PathSource.BODY, path.text()).map(found -> evaluations.jsonText(found, body, limits))
			.orElseGet(PathValue.NoPlace::new);
	}

	private KeptResult valueInJson(Object json, PathSource source, ReferencePath path) {
		if (source == PathSource.BODY && hasARound(path)) {
			ReferencePath definitePart = path.definitePart();
			return forEachRound(definitePart, valueInJson(json, source, definitePart.text()));
		}
		return new Single(valueInJson(json, source, withAnyRound(path)));
	}

	private PathValue valueInJson(Object json, PathSource source, String jsonPath) {
		return pathOf(source, jsonPath).map(path -> evaluations.jsonTextIn(json, path, limits))
			.orElseGet(PathValue.NoPlace::new);
	}

	private KeptResult forEachRound(ReferencePath definitePart, PathValue value) {
		if (!(value instanceof JsonText text)) {
			return new Single(value);
		}
		// A null in the data has no place in it, as a text has none. But the path dialect evaluates no path in a value
		// that is null itself, so an empty text takes its role.
		boolean isNullInTheData = text.equals(NULL) && !isFullValue(definitePart);
		return new DefinitePart(text, evaluations.keep(isNullInTheData ? EMPTY_TEXT : text));
	}

	private static boolean isFullValue(ReferencePath path) {
		return path.text().equals(FULL_VALUE);
	}

	private static boolean hasARound(ReferencePath path) {
		return !path.indexLoops().isEmpty();
	}

	private static String withAnyRound(ReferencePath path) {
		return path.inRound(_ -> 0);
	}

}
