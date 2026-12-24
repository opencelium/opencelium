package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.ocel.ValueQuestion;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * Keeps the results of the nodes of 1 run in memory, and gives a later node the value of each reference to them. The
 * engine makes it at the start of a run and writes the result of each node 1 time, when the node ends. A result does not
 * change after that. The values can be credentials, so no text form, no reason and no error message shows one.
 * <p>
 * It keeps the response of a node, and it knows no other data of the run: the request of a node, a round of a LOOP, the
 * start data, a global variable and an item of a connector are missing values.
 * <p>
 * The nodes of parallel branches end and ask at the same time on different threads, and the class is safe for that.
 */
public final class ExecutionData {

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	/** The response of each node that ended, by the alias of the node; empty for a node that got none. */
	private final Map<String, Optional<ReceivedResponse>> responses = new ConcurrentHashMap<>();

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for this run, from the start of the run
	 */
	public ExecutionData(EvaluationThreads evaluations, PathLimits limits) {
		this.evaluations = Objects.requireNonNull(evaluations, "evaluations");
		this.limits = Objects.requireNonNull(limits, "limits");
	}

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for this run, from the start of the run
	 * @param references  the references of each node, also in its expressions, by the alias of the node; a node that is
	 *                    not in the map has no reference
	 */
	public ExecutionData(EvaluationThreads evaluations, PathLimits limits,
			Map<String, List<WorkflowReference>> references) {
		this(evaluations, limits);
	}

	/**
	 * Keeps the response of a node that ended.
	 *
	 * @param alias    the alias of the node
	 * @param response the response that the node got
	 * @throws IllegalStateException                      when the node has a result: the engine wrote it 2 times. The
	 *                                                    first result stays.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted while the run
	 *                                                    evaluates a path, because the node is cancelled. The thread
	 *                                                    keeps its interrupt flag, the exception shows no value, and the
	 *                                                    run keeps nothing of the response.
	 */
	public void nodeEnded(String alias, ReceivedResponse response) {
		keep(alias, Optional.of(response));
	}

	/**
	 * Keeps the end of a node that sent its request and got no response, for example at a time limit.
	 *
	 * @param alias the alias of the node
	 * @throws IllegalStateException when the node has a result: the engine wrote it 2 times. The first result stays.
	 */
	public void nodeEndedWithoutResponse(String alias) {
		keep(alias, Optional.empty());
	}

	/**
	 * Ends the reads of a node that has no result: an IF node after its condition, or a node that does not execute. The
	 * end of each other node also ends its reads.
	 *
	 * @param alias the alias of the node
	 * @throws IllegalStateException when the reads of the node have ended: the engine wrote their end 2 times
	 */
	public void readsEnded(String alias) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param reader the alias of the node with the references
	 * @return the values that this node reads
	 */
	public RunValues viewOf(String reader) {
		Objects.requireNonNull(reader, "reader");
		return this::answerOf;
	}

	/**
	 * Shows a test what the run holds. The engine asks only through {@link #viewOf}. A text can be a credential, so no
	 * log line shows it.
	 *
	 * @return a copy with the compact JSON text of each value that the run holds, for example {@code 4711}. It is the
	 *         content of the store without a look at the readers, so a value that no node can read again is in it until
	 *         the run deletes the value. A missing value and an error have no text.
	 */
	Set<String> keptValues() {
		throw new UnsupportedOperationException();
	}

	private void keep(String alias, Optional<ReceivedResponse> response) {
		if (responses.putIfAbsent(alias, response) != null) {
			throw new IllegalStateException("A node has 1 result, and the engine wrote a second one.");
		}
	}

	private ValueAnswer answerOf(ValueQuestion question) {
		return switch (question) {
			case ReferenceValue(NodeData data) -> answerOf(data);
			case ReferenceValue(RoundElement _), ReferenceValue(RoundNumber _) -> new Missing(MissingReason.NOT_EXECUTED);
			case ReferenceValue(StartData _) -> new Missing(MissingReason.NO_PART);
			case ReferenceValue(GlobalParam _) -> new Missing(MissingReason.NO_VARIABLE);
			case ItemValue _ -> new Missing(MissingReason.NO_ITEM);
		};
	}

	private ValueAnswer answerOf(NodeData data) {
		Optional<ReceivedResponse> kept = responses.getOrDefault(data.alias(), Optional.empty());
		if (kept.isEmpty()) {
			return new Missing(MissingReason.NOT_EXECUTED);
		}
		if (!data.rounds().isEmpty() || !data.path().indexLoops().isEmpty()) {
			// The response belongs to no round, so it is not the value of the round that the reference names.
			return new Missing(MissingReason.NO_ROUND);
		}
		ReceivedResponse response = kept.get();
		return switch (data.part()) {
			case REQUEST_PATH, REQUEST_QUERY, REQUEST_HEADER, REQUEST_BODY -> new Missing(MissingReason.NO_PART);
			case RESPONSE_STATUS -> new Value(response.statusCode(), false);
			case RESPONSE_HEADER -> answerAt(PathSource.HEADER, data.path(), response);
			case RESPONSE_BODY -> response.body().isEmpty() ? new Missing(MissingReason.NO_PART)
					: answerAt(PathSource.BODY, data.path(), response);
		};
	}

	private ValueAnswer answerAt(PathSource source, ReferencePath place, ReceivedResponse response) {
		InvokerPath path;
		try {
			path = new InvokerPath(source, place.text());
		}
		catch (IllegalArgumentException tooLong) {
			// A reference to a header can have 2 characters more than a path of the path dialect.
			return new Missing(MissingReason.NO_PLACE);
		}
		return switch (evaluations.value(path, response, limits)) {
			case PathValue.Found(Object value) -> new Value(value, false);
			case PathValue.NoPlace _, PathValue.NoResult _ -> new Missing(MissingReason.NO_PLACE);
			case PathValue.NotReadable _ -> new Missing(MissingReason.NOT_READABLE);
			case PathValue.AboveLimit(ExceededLimit limit) -> new ValueAnswer.AboveLimit(limit);
		};
	}

}
