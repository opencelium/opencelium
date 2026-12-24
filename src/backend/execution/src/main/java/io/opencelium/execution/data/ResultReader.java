package io.opencelium.execution.data;

import java.util.Map;
import java.util.Optional;

import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.NodePart;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.StartPart;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * Finds what a run keeps for a reference in the result of a node or in the data of the start: the value as a JSON text,
 * or why there is none. The text is a copy, so the run needs the result and the data of the start no more.
 * <p>
 * Only the node that asks knows the number of a round. So for a path with such a number in a bracket, the run keeps the
 * full part, and the answer evaluates the path in it. The headers have no array, so a path to them finds the same with
 * each number, and the run evaluates it here.
 */
final class ResultReader {

	/** The path that gives the full value. */
	static final String FULL_VALUE = "$";

	private static final KeptResult NOT_EXECUTED = new None(MissingReason.NOT_EXECUTED);

	private static final KeptResult NO_PART = new None(MissingReason.NO_PART);

	private static final KeptResult NO_VARIABLE = new None(MissingReason.NO_VARIABLE);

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

	/** @param response the response that the node got; empty when it got none */
	KeptResult read(NodeData data, NodeRequest request, Optional<ReceivedResponse> response) {
		ReferencePath path = data.path();
		return switch (data.part()) {
			case REQUEST_PATH -> partOf(request.path(), PathSource.BODY, path);
			case REQUEST_QUERY -> partOf(request.query(), PathSource.BODY, path);
			case REQUEST_HEADER -> partOf(request.header(), PathSource.HEADER, path);
			case REQUEST_BODY -> partOf(request.body(), PathSource.BODY, path);
			case RESPONSE_STATUS -> response.map(ResultReader::statusOf).orElse(NOT_EXECUTED);
			case RESPONSE_HEADER -> response.map(received -> headerOf(received, path)).orElse(NOT_EXECUTED);
			case RESPONSE_BODY -> response.map(received -> bodyOf(received, path)).orElse(NOT_EXECUTED);
		};
	}

	/** @param webhook the start data; empty for a run that no webhook started */
	KeptResult read(StartData data, Optional<WebhookRequest> webhook) {
		return webhook.map(request -> partOf(request, data.part(), data.path())).orElse(NO_PART);
	}

	/** @param globalVariables the value of each global variable of the run, by its name; a value can be {@code null} */
	KeptResult read(GlobalParam param, Map<String, ?> globalVariables) {
		return globalVariables.containsKey(param.name())
				? new Single(valueInJson(globalVariables.get(param.name()), PathSource.BODY, param.path())) : NO_VARIABLE;
	}

	/**
	 * @return the path that gives the value in the kept text, when the run keeps the full data for the reference; empty
	 *         when the kept text is the value
	 */
	static Optional<ReferencePath> pathInTheText(WorkflowReference reference) {
		return switch (reference) {
			case NodeData data when data.part() == NodePart.REQUEST_HEADER
					|| data.part() == NodePart.RESPONSE_HEADER -> Optional.empty();
			case NodeData data -> Optional.of(data.path()).filter(ResultReader::needsTheFullPart);
			case StartData data when data.part() == StartPart.HEADER -> Optional.empty();
			case StartData data -> Optional.of(data.path()).filter(ResultReader::needsTheFullPart);
			case GlobalParam param -> Optional.of(param.path()).filter(ResultReader::needsTheFullPart);
			case RoundElement element -> Optional.of(element.path());
			case RoundNumber _ -> Optional.empty();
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

	private static boolean needsTheFullPart(ReferencePath path) {
		return !path.indexLoops().isEmpty();
	}

	/** Each part of a request is a JSON value, whatever its header {@code Content-Type} says. */
	private KeptResult partOf(RequestPart part, PathSource source, ReferencePath path) {
		return switch (part) {
			case RequestPart.None _ -> NO_PART;
			case RequestPart.Content(Object value) -> new Single(valueInJson(value, source, path));
			case RequestPart.Secret _ -> throw new UnsupportedOperationException("The read of a part with a secret.");
		};
	}

	private KeptResult partOf(WebhookRequest webhook, StartPart part, ReferencePath path) {
		return switch (part) {
			case QUERY -> new Single(valueInJson(webhook.query(), PathSource.BODY, path));
			case HEADER -> headerOf(ReceivedResponse.withoutStatusCode(webhook.headers(), webhook.body()), path);
			case BODY -> bodyOf(ReceivedResponse.withoutStatusCode(webhook.headers(), webhook.body()), path);
		};
	}

	private static KeptResult statusOf(ReceivedResponse response) {
		return new Single(new JsonText(Integer.toString(response.statusCode())));
	}

	private KeptResult headerOf(ReceivedResponse response, ReferencePath path) {
		return new Single(valueIn(response, PathSource.HEADER, path));
	}

	private KeptResult bodyOf(ReceivedResponse response, ReferencePath path) {
		if (response.body().isEmpty()) {
			return NO_PART;
		}
		return new Single(needsTheFullPart(path) ? evaluations.bodyText(response, limits)
				: valueIn(response, PathSource.BODY, path));
	}

	private PathValue valueIn(ReceivedResponse response, PathSource source, ReferencePath path) {
		return pathOf(source, withAnyRound(path)).map(found -> evaluations.jsonText(found, response, limits))
			.orElseGet(PathValue.NoPlace::new);
	}

	private PathValue valueInJson(Object json, PathSource source, ReferencePath path) {
		String jsonPath = source == PathSource.BODY && needsTheFullPart(path) ? FULL_VALUE : withAnyRound(path);
		return pathOf(source, jsonPath).map(found -> evaluations.jsonTextIn(json, found, limits))
			.orElseGet(PathValue.NoPlace::new);
	}

	/** @return the JSONPath; the path has a number of a round only for the headers, where each number finds the same */
	private static String withAnyRound(ReferencePath path) {
		return path.inRound(_ -> 0);
	}

}
