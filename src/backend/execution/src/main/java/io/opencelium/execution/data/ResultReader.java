package io.opencelium.execution.data;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.SecretVariable;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.StartPart;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * Finds what a run keeps for a reference in the result of a node or in the data of the start: the value as a JSON text,
 * or why there is none. The text is a copy, so the run needs the result and the data of the start no more.
 * <p>
 * All paths to the body of a response need 1 parse of it, and so do all paths to the result of a script and to the body of
 * the start data, because the reader keeps the body for them until it has read all of them. In each other part and in a
 * global variable, each path reads the data again.
 * <p>
 * Only the node that asks knows the number of a round. So for a path with such a number in a bracket, the run keeps the
 * value at the definite part of the path, and the answer evaluates the rest of the path from there. The headers have no
 * array, so a path to them finds the same with each number, and the run evaluates it here.
 * <p>
 * A run keeps no value of a secret global variable. It keeps the operation that gives the plaintext, and the answer
 * evaluates the path in the plaintext. For a part of a request that got such a value, it keeps only that fact.
 */
final class ResultReader {

	/** The path that gives the full value. */
	static final String FULL_VALUE = "$";

	private static final JsonText NULL = new JsonText("null");

	private static final JsonText EMPTY_TEXT = new JsonText("\"\"");

	/** The message of a node without a readable response and of a run without a webhook; no path reads it. */
	private static final ReceivedResponse NO_MESSAGE = ReceivedResponse.withoutStatusCode(Map.of(), "");

	/** The result of a script is always JSON, so it is read as a body with this media type. */
	private static final Map<String, List<String>> JSON = Map.of("Content-Type", List.of("application/json"));

	private static final KeptResult NOT_EXECUTED = new None(MissingReason.NOT_EXECUTED);

	private static final KeptResult NO_PART = new None(MissingReason.NO_PART);

	private static final KeptResult NO_VARIABLE = new None(MissingReason.NO_VARIABLE);

	private static final KeptResult SECRET_PART = new SecretPart();

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for the run
	 */
	ResultReader(EvaluationThreads evaluations, PathLimits limits) {
		this.evaluations = evaluations;
		this.limits = limits;
	}

	/**
	 * @param reads    1 reference for each value that the run keeps
	 * @param response the response of the node that a later node can read; empty when there is none
	 * @param failed   {@code true} when the request of the node failed
	 * @return the result for each reference, by the key of the kept value
	 */
	Map<DataKey, KeptResult> read(Collection<NodeData> reads, NodeRequest request, Optional<ReceivedResponse> response,
			boolean failed) {
		Map<DataKey, KeptResult> results = new HashMap<>();
		try (KeptBody body = evaluations.keep(response.orElse(NO_MESSAGE))) {
			reads.forEach(
					data -> results.put(DataKey.ofKeptValue(data), read(data, request, response, body, failed)));
		}
		return results;
	}

	/**
	 * @param reads   1 reference for each value that the run keeps
	 * @param webhook the start data; empty for a run that no webhook started
	 * @return the result for each reference, by the key of the kept value
	 */
	Map<DataKey, KeptResult> read(Collection<StartData> reads, Optional<WebhookRequest> webhook) {
		Map<DataKey, KeptResult> results = new HashMap<>();
		ReceivedResponse message = webhook
			.map(request -> ReceivedResponse.withoutStatusCode(request.headers(), request.body()))
			.orElse(NO_MESSAGE);
		try (KeptBody body = evaluations.keep(message)) {
			reads.forEach(data -> results.put(DataKey.ofKeptValue(data),
					webhook.map(request -> partOf(request, data.part(), data.path(), message, body)).orElse(NO_PART)));
		}
		return results;
	}

	/**
	 * @param reads  1 reference for each value that the run keeps
	 * @param result the result of a script node as a JSON text
	 * @return the result for each reference, by the key of the kept value
	 */
	Map<DataKey, KeptResult> read(Collection<ScriptResult> reads, String result) {
		Map<DataKey, KeptResult> results = new HashMap<>();
		ReceivedResponse message = ReceivedResponse.withoutStatusCode(JSON, result);
		try (KeptBody body = evaluations.keep(message)) {
			reads.forEach(script -> results.put(DataKey.ofKeptValue(script), bodyOf(message, body, script.path())));
		}
		return results;
	}

	/** @param body the body of the response, for all references of the node */
	private KeptResult read(NodeData data, NodeRequest request, Optional<ReceivedResponse> response, KeptBody body,
			boolean failed) {
		ReferencePath path = data.path();
		return switch (data.part()) {
			case REQUEST_PATH -> partOf(request.path(), PathSource.BODY, path);
			case REQUEST_QUERY -> partOf(request.query(), PathSource.BODY, path);
			case REQUEST_HEADER -> partOf(request.header(), PathSource.HEADER, path);
			case REQUEST_BODY -> partOf(request.body(), PathSource.BODY, path);
			case RESPONSE_STATUS -> response.map(ResultReader::statusOf).orElse(NOT_EXECUTED);
			case RESPONSE_HEADER -> response.map(received -> headerOf(received, path)).orElse(NOT_EXECUTED);
			case RESPONSE_BODY -> response.map(received -> bodyOf(received, body, path)).orElse(NOT_EXECUTED);
			case FAILED -> new Single(new JsonText(Boolean.toString(failed)));
		};
	}

	/**
	 * Reads a global variable. For a secret one, it calls and evaluates nothing yet: the result is the operation, for
	 * {@link #valueInPlaintext}.
	 *
	 * @param globalVariables the value of each global variable that is not secret, by its name; a value can be
	 *                        {@code null}
	 * @param secretVariables the operation that gives the plaintext of each secret global variable, by its name
	 */
	KeptResult read(GlobalParam param, Map<String, ?> globalVariables, Map<String, Supplier<String>> secretVariables) {
		if (secretVariables.containsKey(param.name())) {
			return new SecretVariable(secretVariables.get(param.name()));
		}
		return globalVariables.containsKey(param.name())
				? valueInJson(globalVariables.get(param.name()), PathSource.BODY, param.path()) : NO_VARIABLE;
	}

	/**
	 * Gives the value of a secret global variable for 1 answer. It has the limits of a global variable that is not secret.
	 *
	 * @param plaintext the operation of the engine
	 * @param fullPath  the full path of the reference, with the number of the round in each bracket; empty when it is too
	 *                  long
	 * @return the value, or the reason why the path gives none; never a {@link JsonText}
	 * @throws IllegalStateException when the operation fails or gives no text, which is an error of the engine
	 */
	PathValue valueInPlaintext(Supplier<String> plaintext, Optional<InvokerPath> fullPath) {
		String text = textOf(plaintext);
		return fullPath.map(path -> evaluations.valueInText(text, path, limits)).orElseGet(PathValue.NoPlace::new);
	}

	/**
	 * @param kept what the run has for the reference
	 * @return the path that gives the value from the kept text, when the run keeps the value at the definite part for the
	 *         reference or the element of a round, or in the plaintext of a secret global variable; empty when the kept
	 *         text is the value
	 */
	static Optional<ReferencePath> pathInTheText(WorkflowReference reference, KeptResult kept) {
		return switch (reference) {
			case GlobalParam param when kept instanceof SecretVariable -> Optional.of(param.path());
			case RoundElement element -> Optional.of(element.path());
			default -> DataKey.pathWithARound(reference).map(ReferencePath::fromDefinitePart);
		};
	}

	/**
	 * @return the path; empty when the text is longer than a path of the path dialect. The path of a reference to a header
	 *         can have 2 characters more, and the number of a round can have more digits than the check of the reference
	 *         counted.
	 */
	static Optional<InvokerPath> pathOf(PathSource source, String jsonPath) {
		try {
			return Optional.of(new InvokerPath(source, jsonPath));
		}
		catch (IllegalArgumentException tooLong) {
			return Optional.empty();
		}
	}

	/** Each part of a request is a JSON value, whatever its header {@code Content-Type} says. */
	private KeptResult partOf(RequestPart part, PathSource source, ReferencePath path) {
		return switch (part) {
			case RequestPart.None _ -> NO_PART;
			case RequestPart.Content(Object value) -> valueInJson(value, source, path);
			case RequestPart.Secret _ -> SECRET_PART;
		};
	}

	/**
	 * @param message the headers and the body of the webhook
	 * @param body    the same body, for all references of the run
	 */
	private KeptResult partOf(WebhookRequest webhook, StartPart part, ReferencePath path, ReceivedResponse message,
			KeptBody body) {
		return switch (part) {
			case QUERY -> valueInJson(webhook.query(), PathSource.BODY, path);
			case HEADER -> headerOf(message, path);
			case BODY -> bodyOf(message, body, path);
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

	/** @param body the body of the response, for all paths */
	private KeptResult bodyOf(ReceivedResponse response, KeptBody body, ReferencePath path) {
		if (response.body().isEmpty()) {
			return NO_PART;
		}
		if (!hasARound(path)) {
			return new Single(valueInBody(body, path));
		}
		ReferencePath definitePart = path.definitePart();
		// A body that is no JSON is a value as a text, but no path goes on from it.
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

	/**
	 * Keeps the value at the definite part, so that the rest of the path finds the same from it as in the full data. A
	 * {@code null} in the data has no place in it, as a text has none. But the path dialect evaluates no path in a value that
	 * is {@code null} itself, so an empty text takes its role.
	 */
	private KeptResult forEachRound(ReferencePath definitePart, PathValue value) {
		if (!(value instanceof JsonText text)) {
			return new Single(value);
		}
		boolean isNullInTheData = text.equals(NULL) && !isFullValue(definitePart);
		return new DefinitePart(text, evaluations.keep(isNullInTheData ? EMPTY_TEXT : text));
	}

	private static boolean isFullValue(ReferencePath path) {
		return path.text().equals(FULL_VALUE);
	}

	private static boolean hasARound(ReferencePath path) {
		return !path.indexLoops().isEmpty();
	}

	/** @return the JSONPath; the path has a number of a round only for the headers, where each number finds the same */
	private static String withAnyRound(ReferencePath path) {
		return path.inRound(_ -> 0);
	}

}
