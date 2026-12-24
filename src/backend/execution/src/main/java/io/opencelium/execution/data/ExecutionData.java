package io.opencelium.execution.data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;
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
 * Keeps the values that the nodes of 1 run read from the results of other nodes, and gives a node the value of each of
 * its references. The engine makes it at the start of a run with the references of each node, and it writes the end of
 * each node 1 time. The values can be credentials, so no text form, no reason and no error message shows one.
 * <p>
 * When a node ends, the run evaluates each reference of a later node to its response. It keeps only the values that it
 * finds, as JSON texts, and nothing else of the response. A value stays until the reads of its last reader end, and it
 * does not change in that time. A reference without a value, or above a limit, has no effect until a node asks for it. A
 * second end of a node, a question after the end of the node that asks, and a question with a reference that the start
 * did not name are errors of the engine: the value can be deleted, so a missing value would be a wrong answer.
 * <p>
 * It knows no other data of the run: the request of a node, a round of a LOOP, the start data, a global variable and an
 * item of a connector are missing values.
 * <p>
 * The nodes of parallel branches end and ask at the same time on different threads, and the class is safe for that. An
 * evaluation can be long, and no other node of the run waits for its end.
 */
public final class ExecutionData {

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	private final KeptValues values;

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for this run, from the start of the run
	 * @param references  the references of each node, also in its expressions, by the alias of the node; a node that is
	 *                    not in the map has no reference
	 */
	public ExecutionData(EvaluationThreads evaluations, PathLimits limits,
			Map<String, List<WorkflowReference>> references) {
		this.evaluations = Objects.requireNonNull(evaluations, "evaluations");
		this.limits = Objects.requireNonNull(limits, "limits");
		this.values = new KeptValues(Objects.requireNonNull(references, "references"));
	}

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for this run, from the start of the run
	 * @param order       the order of the workflow, which gives the LOOPs around each node
	 * @param references  the references of each node, also in its expressions, by the alias of the node; a node that is
	 *                    not in the map has no reference
	 */
	public ExecutionData(EvaluationThreads evaluations, PathLimits limits, List<OrderEntry> order,
			Map<String, List<WorkflowReference>> references) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Starts a LOOP with its list, before its first round. It also ends the reads of the LOOP node, which reads the list.
	 *
	 * @param loop   the alias of the LOOP
	 * @param rounds the number of the current round of each LOOP around this LOOP, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it. The first round of a LOOP is 0.
	 * @param items  the element of each round, which is a JSON value as {@link Value} describes it; empty for a LOOP with
	 *               0 rounds
	 * @throws IllegalStateException when the reads of the LOOP node have ended in these rounds: the engine wrote the
	 *                               start 2 times. The first list stays.
	 */
	public void loopStarted(String loop, List<Integer> rounds, List<?> items) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Ends the reads of each node in 1 round of a LOOP, and deletes the element of the round. Only the values for a node
	 * after the LOOP stay.
	 *
	 * @param loop   the alias of the LOOP
	 * @param rounds the number of the round of each LOOP from the outer LOOP to this LOOP; the last number is the round
	 *               that ended
	 * @throws IllegalStateException when the round has ended: the engine wrote its end 2 times
	 */
	public void roundEnded(String loop, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Ends the reads of all nodes in a LOOP after its last round, also of the values from outside the LOOP.
	 *
	 * @param loop   the alias of the LOOP
	 * @param rounds the number of the current round of each LOOP around this LOOP, from the outer LOOP to the inner LOOP
	 * @throws IllegalStateException when the LOOP has ended in these rounds: the engine wrote its end 2 times
	 */
	public void loopEnded(String loop, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Ends the reads of a node that got a response, and keeps the values of the response that other nodes can still
	 * read.
	 *
	 * @param alias    the alias of the node
	 * @param response the response that the node got
	 * @throws IllegalStateException                      when the node has ended: the engine wrote its end 2 times. The
	 *                                                    first result stays.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted while the run
	 *                                                    evaluates a path, because the node is cancelled. The thread
	 *                                                    keeps its interrupt flag, the exception shows no value, and the
	 *                                                    run keeps nothing of the response. The reads of the node have
	 *                                                    ended.
	 */
	public void nodeEnded(String alias, ReceivedResponse response) {
		Objects.requireNonNull(response, "response");
		values.endReads(alias);
		Map<DataKey, PathValue> found = new HashMap<>();
		values.readsOf(alias)
			.forEach((key, data) -> resultOf(data, response).ifPresent(result -> found.put(key, result)));
		values.keep(alias, found);
	}

	/**
	 * Ends the reads of a node that got a response in its current rounds, and keeps the values of the response that other
	 * nodes can still read.
	 *
	 * @param alias    the alias of the node
	 * @param rounds   the number of the current round of each LOOP around the node, from the outer LOOP to the inner
	 *                 LOOP; empty when no LOOP is around it
	 * @param response the response that the node got
	 * @throws IllegalStateException                      when the node has ended in these rounds, or when the round has
	 *                                                    ended. The first result stays.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted while the run
	 *                                                    evaluates a path, because the node is cancelled. The thread
	 *                                                    keeps its interrupt flag, the exception shows no value, and the
	 *                                                    run keeps nothing of the response. The reads of the node have
	 *                                                    ended.
	 */
	public void nodeEnded(String alias, List<Integer> rounds, ReceivedResponse response) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Ends the reads of a node that sent its request and got no response, for example at a time limit.
	 *
	 * @param alias the alias of the node
	 * @throws IllegalStateException when the node has ended: the engine wrote its end 2 times. The first result stays.
	 */
	public void nodeEndedWithoutResponse(String alias) {
		values.endReads(alias);
	}

	/**
	 * Ends the reads of a node that sent its request in its current rounds and got no response, for example at a time
	 * limit.
	 *
	 * @param alias  the alias of the node
	 * @param rounds the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it
	 * @throws IllegalStateException when the node has ended in these rounds, or when the round has ended. The first
	 *                               result stays.
	 */
	public void nodeEndedWithoutResponse(String alias, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Ends the reads of a node that has no result: an IF node after its condition, or a node that does not execute. The
	 * end of each other node also ends its reads.
	 *
	 * @param alias the alias of the node
	 * @throws IllegalStateException when the reads of the node have ended: the engine wrote their end 2 times
	 */
	public void readsEnded(String alias) {
		values.endReads(alias);
	}

	/**
	 * Ends the reads of a node that has no result in its current rounds: an IF node after its condition, or a node that
	 * does not execute. The end of each other node also ends its reads. For a LOOP that does not execute, it also ends the
	 * reads of each node in the LOOP, because these nodes have no round.
	 *
	 * @param alias  the alias of the node
	 * @param rounds the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it
	 * @throws IllegalStateException when the reads of the node have ended in these rounds, or when the round has ended
	 */
	public void readsEnded(String alias, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param reader the alias of the node with the references
	 * @return the values that this node reads, until the end of its reads
	 */
	public RunValues viewOf(String reader) {
		Objects.requireNonNull(reader, "reader");
		return question -> answerOf(reader, question);
	}

	/**
	 * @param reader the alias of the node with the references
	 * @param rounds the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it
	 * @return the values that this node reads in these rounds, until the end of its reads
	 */
	public RunValues viewOf(String reader, List<Integer> rounds) {
		throw new UnsupportedOperationException();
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
		return values.texts();
	}

	/** @return the result of the path of the reference; empty when the response does not have the data */
	private Optional<PathValue> resultOf(NodeData data, ReceivedResponse response) {
		if (namesARound(data)) {
			// The response belongs to no round, so it is not the value of the round that the reference names.
			return Optional.empty();
		}
		return switch (data.part()) {
			case REQUEST_PATH, REQUEST_QUERY, REQUEST_HEADER, REQUEST_BODY -> Optional.empty();
			case RESPONSE_STATUS -> Optional.of(new PathValue.JsonText(Integer.toString(response.statusCode())));
			case RESPONSE_HEADER -> Optional.of(resultAt(PathSource.HEADER, data.path(), response));
			case RESPONSE_BODY -> response.body().isEmpty() ? Optional.empty()
					: Optional.of(resultAt(PathSource.BODY, data.path(), response));
		};
	}

	private PathValue resultAt(PathSource source, ReferencePath place, ReceivedResponse response) {
		InvokerPath path;
		try {
			path = new InvokerPath(source, place.text());
		}
		catch (IllegalArgumentException tooLong) {
			// A reference to a header can have 2 characters more than a path of the path dialect.
			return new PathValue.NoPlace();
		}
		return evaluations.jsonText(path, response, limits);
	}

	private ValueAnswer answerOf(String reader, ValueQuestion question) {
		return switch (question) {
			case ReferenceValue(WorkflowReference reference) -> values.read(reader, reference)
				.map(this::answerOf)
				.orElseGet(() -> new Missing(reasonOf(reference)));
			case ItemValue _ -> {
				values.checkOpen(reader);
				yield new Missing(MissingReason.NO_ITEM);
			}
		};
	}

	private ValueAnswer answerOf(PathValue result) {
		return switch (result) {
			case PathValue.JsonText text -> answerOf(evaluations.value(text, limits));
			case PathValue.Found(Object value) -> new Value(value, false);
			case PathValue.NoPlace _, PathValue.NoResult _ -> new Missing(MissingReason.NO_PLACE);
			case PathValue.NotReadable _ -> new Missing(MissingReason.NOT_READABLE);
			case PathValue.AboveLimit(ExceededLimit limit) -> new ValueAnswer.AboveLimit(limit);
		};
	}

	/** @return why the run keeps no result for the reference */
	private MissingReason reasonOf(WorkflowReference reference) {
		return switch (reference) {
			case NodeData data when !values.hasResponse(data.alias()) -> MissingReason.NOT_EXECUTED;
			case NodeData data -> namesARound(data) ? MissingReason.NO_ROUND : MissingReason.NO_PART;
			case RoundElement _, RoundNumber _ -> MissingReason.NOT_EXECUTED;
			case StartData _ -> MissingReason.NO_PART;
			case GlobalParam _ -> MissingReason.NO_VARIABLE;
		};
	}

	private static boolean namesARound(NodeData data) {
		return !data.rounds().isEmpty() || !data.path().indexLoops().isEmpty();
	}

}
