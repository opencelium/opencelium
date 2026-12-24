package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.Single;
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
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.NodePart;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * Keeps the values that the nodes of 1 run read from the results of other nodes and from the lists of the LOOPs, and
 * gives a node the value of each of its references. The engine makes it at the start of a run with the order of the
 * workflow and the references of each node, and it writes the end of each node, of each round and of each LOOP 1 time.
 * The values can be credentials, so no text form, no reason and no error message shows one.
 * <p>
 * When a node ends, the run evaluates each reference of a later node to its response. It keeps only the values that it
 * finds, as JSON texts, and nothing else of the response. Only a path with the number of a round in a bracket needs the
 * full body: the run evaluates it when a node asks. A value stays until the reads of its last reader end, and it does not
 * change in that time. A reference without a value, or above a limit, has no effect until a node asks for it. A second
 * end of a node, a question after the end of the node that asks, and a question with a reference that the start did not
 * name are errors of the engine: the value can be deleted, so a missing value would be a wrong answer.
 * <p>
 * A node in a LOOP reads the element of its own round, and the results that other nodes have in that round. For a node
 * after the LOOP, the run keeps the result of each round that the reference can select. A value from outside the LOOP
 * stays until the LOOP ends, because each round can read it.
 * <p>
 * In each operation, the rounds of a node are the numbers of the current round of each LOOP around it, from the outer
 * LOOP to the inner LOOP. They are empty when no LOOP is around it, and the first round of a LOOP is 0. A wrong number of
 * rounds, or a node that the order does not name, gives an {@link IllegalArgumentException}. A round that has ended or
 * that the LOOP does not have gives an {@link IllegalStateException}.
 * <p>
 * It knows no other data of the run: the request of a node, the start data, a global variable and an item of a connector
 * are missing values.
 * <p>
 * The nodes of parallel branches and of parallel rounds end and ask at the same time on different threads, and the class
 * is safe for that. An evaluation can be long, and no other node of the run waits for its end.
 */
public final class ExecutionData {

	/** The path that gives the full value. */
	private static final String FULL_VALUE = "$";

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	private final ReadPlan plan;

	private final KeptValues values;

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param limits      the limits of an evaluation for this run, from the start of the run
	 * @param order       the order of the workflow, which gives the LOOPs around each node
	 * @param references  the references of each node, also in its expressions, by the alias of the node; a node that is
	 *                    not in the map has no reference. The check of the workflow examined that each reader can read its
	 *                    data.
	 */
	public ExecutionData(EvaluationThreads evaluations, PathLimits limits, List<OrderEntry> order,
			Map<String, List<WorkflowReference>> references) {
		this.evaluations = Objects.requireNonNull(evaluations, "evaluations");
		this.limits = Objects.requireNonNull(limits, "limits");
		this.plan = new ReadPlan(Objects.requireNonNull(order, "order"),
				Objects.requireNonNull(references, "references"));
		this.values = new KeptValues(plan);
	}

	/**
	 * @param evaluations evaluates the path of each reference
	 * @param start       all data of the run from its start
	 */
	public ExecutionData(EvaluationThreads evaluations, RunStart start) {
		throw new UnsupportedOperationException("The start data, the global variables and the items of a run");
	}

	/**
	 * Starts a LOOP with its list, before its first round. It also ends the reads of the LOOP node, which reads the list.
	 * The run keeps each element as a JSON text, and not the list of the caller. An element above a limit has no effect
	 * until a node asks for it.
	 *
	 * @param loop   the alias of the LOOP
	 * @param rounds the number of the current round of each LOOP around this LOOP, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it. The first round of a LOOP is 0.
	 * @param items  the element of each round, which is a JSON value as {@link Value} describes it; empty for a LOOP with
	 *               0 rounds
	 * @throws IllegalStateException                      when the reads of the LOOP node have ended in these rounds: the
	 *                                                    engine wrote the start 2 times. The first list stays.
	 * @throws java.util.concurrent.CancellationException when the thread is interrupted while the run writes the text of
	 *                                                    an element, because the LOOP is cancelled. The thread keeps its
	 *                                                    interrupt flag, the exception shows no value, and the LOOP does
	 *                                                    not start. The reads of the LOOP node have ended.
	 */
	public void loopStarted(String loop, List<Integer> rounds, List<?> items) {
		Objects.requireNonNull(items, "items");
		values.endReads(loop, rounds);
		List<PathValue> elements = new ArrayList<>(items.size());
		items.forEach(item -> elements.add(evaluations.jsonText(item, limits)));
		values.startLoop(loop, rounds, elements);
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
		values.endRound(loop, rounds);
	}

	/**
	 * Ends the reads of all nodes in a LOOP after its last round, also of the values from outside the LOOP.
	 *
	 * @param loop   the alias of the LOOP
	 * @param rounds the number of the current round of each LOOP around this LOOP, from the outer LOOP to the inner LOOP
	 * @throws IllegalStateException when the LOOP has ended in these rounds: the engine wrote its end 2 times
	 */
	public void loopEnded(String loop, List<Integer> rounds) {
		values.endLoop(loop, rounds);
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
		Objects.requireNonNull(response, "response");
		values.endReads(alias, rounds);
		Map<DataKey, KeptResult> results = new HashMap<>();
		values.readsOf(alias, rounds).forEach(read -> results.put(read.key(), resultOf(read.reference(), response)));
		values.keep(alias, rounds, results);
	}

	/**
	 * Ends the reads of a node that got a response in its current rounds, and keeps the values of its request and of the
	 * response that other nodes can still read.
	 *
	 * @param alias    the alias of the node
	 * @param rounds   the number of the current round of each LOOP around the node, from the outer LOOP to the inner
	 *                 LOOP; empty when no LOOP is around it
	 * @param request  the request that the node sent
	 * @param response the response that the node got
	 * @throws IllegalStateException                      when the node has ended in these rounds, or when the round has
	 *                                                    ended. The first result stays.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted while the run
	 *                                                    evaluates a path, because the node is cancelled. The thread
	 *                                                    keeps its interrupt flag, the exception shows no value, and the
	 *                                                    run keeps nothing of the request and of the response. The reads
	 *                                                    of the node have ended.
	 */
	public void nodeEnded(String alias, List<Integer> rounds, NodeRequest request, ReceivedResponse response) {
		throw new UnsupportedOperationException("The values of the request of a node");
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
		values.endReads(alias, rounds);
	}

	/**
	 * Ends the reads of a node that sent its request in its current rounds and got no response, for example at a time
	 * limit, and keeps the values of the request that other nodes can still read.
	 *
	 * @param alias   the alias of the node
	 * @param rounds  the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *                empty when no LOOP is around it
	 * @param request the request that the node sent
	 * @throws IllegalStateException                      when the node has ended in these rounds, or when the round has
	 *                                                    ended. The first result stays.
	 * @throws java.util.concurrent.CancellationException when the thread of the node is interrupted while the run
	 *                                                    evaluates a path, because the node is cancelled. The thread
	 *                                                    keeps its interrupt flag, the exception shows no value, and the
	 *                                                    run keeps nothing of the request. The reads of the node have
	 *                                                    ended.
	 */
	public void nodeEndedWithoutResponse(String alias, List<Integer> rounds, NodeRequest request) {
		throw new UnsupportedOperationException("The values of the request of a node");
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
		values.endReadsWithoutResult(alias, rounds);
	}

	/**
	 * @param reader the alias of the node with the references
	 * @param rounds the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it
	 * @return the values that this node reads in these rounds, until the end of its reads
	 */
	public RunValues viewOf(String reader, List<Integer> rounds) {
		Objects.requireNonNull(reader, "reader");
		List<Integer> ownRounds = List.copyOf(rounds);
		return question -> answerOf(reader, ownRounds, question);
	}

	/**
	 * Shows a test what the run holds. The engine asks only through {@link #viewOf}. A text can be a credential, so no
	 * log line shows it.
	 *
	 * @return a copy with the compact JSON text of each value that the run holds, for example {@code 4711}. Each element
	 *         of a LOOP is a text of its own until the end of its round, also when no node reads it. For a path with the
	 *         number of a round, the text is the full body. The set is the content of the store without a look at the
	 *         readers, so a value that no node can read again is in it until the run deletes the value. 2 equal values,
	 *         for example of 2 rounds, are 1 text. A missing value, an error and the number of the rounds have no text.
	 */
	Set<String> keptValues() {
		return values.texts();
	}

	/** @return what the run keeps of the response for the reference */
	private KeptResult resultOf(NodeData data, ReceivedResponse response) {
		return switch (data.part()) {
			case REQUEST_PATH, REQUEST_QUERY, REQUEST_HEADER, REQUEST_BODY -> new None(MissingReason.NO_PART);
			case RESPONSE_STATUS -> new Single(new JsonText(Integer.toString(response.statusCode())));
			case RESPONSE_HEADER -> new Single(resultAt(PathSource.HEADER, data, response));
			case RESPONSE_BODY -> {
				if (response.body().isEmpty()) {
					yield new None(MissingReason.NO_PART);
				}
				yield new Single(needsTheFullBody(data) ? evaluations.bodyText(response, limits)
						: resultAt(PathSource.BODY, data, response));
			}
		};
	}

	/**
	 * Tells if only the reader knows the path: the path has the number of a round of the reader. The headers have no
	 * array, so a path to them finds the same with each number, and it needs no number of the reader.
	 */
	private static boolean needsTheFullBody(NodeData data) {
		return data.part() == NodePart.RESPONSE_BODY && !data.path().indexLoops().isEmpty();
	}

	private PathValue resultAt(PathSource source, NodeData data, ReceivedResponse response) {
		return pathOf(source, data.path().inRound(_ -> 0)).map(path -> evaluations.jsonText(path, response, limits))
			.orElseGet(PathValue.NoPlace::new);
	}

	/**
	 * @return the path; empty when the text is longer than a path of the path dialect. The path of a reference to a header
	 *         can have 2 characters more, and the number of a round can have more digits than the check of the reference
	 *         counted.
	 */
	private static Optional<InvokerPath> pathOf(PathSource source, String jsonPath) {
		try {
			return Optional.of(new InvokerPath(source, jsonPath));
		}
		catch (IllegalArgumentException tooLong) {
			return Optional.empty();
		}
	}

	private ValueAnswer answerOf(String reader, List<Integer> rounds, ValueQuestion question) {
		return switch (question) {
			case ReferenceValue(WorkflowReference reference) ->
				answerOf(values.read(reader, rounds, reference), pathInTheTexts(reference, reader, rounds));
			case ItemValue _ -> {
				values.checkOpen(reader, rounds);
				yield new Missing(MissingReason.NO_ITEM);
			}
		};
	}

	/** @return the JSONPath that gives the value of the reference in each kept text */
	private String pathInTheTexts(WorkflowReference reference, String reader, List<Integer> rounds) {
		return switch (reference) {
			case NodeData data when needsTheFullBody(data) ->
				data.path().inRound(loop -> plan.roundOf(loop, reader, rounds));
			case RoundElement element -> element.path().inRound(loop -> plan.roundOf(loop, reader, rounds));
			case NodeData _, RoundNumber _, StartData _, GlobalParam _ -> FULL_VALUE;
		};
	}

	/** Evaluates the path in all texts of the answer together, because they have 1 time limit. */
	private ValueAnswer answerOf(KeptResult kept, String jsonPath) {
		List<JsonText> texts = new ArrayList<>();
		addTexts(kept, texts);
		List<PathValue> found = pathOf(PathSource.BODY, jsonPath).map(path -> evaluations.values(path, texts, limits))
			.orElseGet(() -> Collections.nCopies(texts.size(), new PathValue.NoPlace()));
		return answerOf(kept, found.iterator());
	}

	private static void addTexts(KeptResult kept, List<JsonText> texts) {
		switch (kept) {
			case Single(JsonText text) -> texts.add(text);
			case Single _, None _ -> {
			}
			case EachRound(List<KeptResult> rounds) -> rounds.forEach(round -> addTexts(round, texts));
		}
	}

	/** @param found the result of the path in each text of {@link #addTexts}, in the same order */
	private static ValueAnswer answerOf(KeptResult kept, Iterator<PathValue> found) {
		return switch (kept) {
			case Single(PathValue result) -> answerOf(result, found);
			case None(MissingReason reason) -> new Missing(reason);
			case EachRound(List<KeptResult> rounds) -> listOf(rounds, found);
		};
	}

	private static ValueAnswer answerOf(PathValue result, Iterator<PathValue> found) {
		return switch (result) {
			case JsonText _ -> answerOf(found.next(), found);
			case PathValue.Found(Object value) -> new Value(value, false);
			case PathValue.NoPlace _, PathValue.NoResult _ -> new Missing(MissingReason.NO_PLACE);
			case PathValue.NotReadable _ -> new Missing(MissingReason.NOT_READABLE);
			case PathValue.AboveLimit(ExceededLimit limit) -> new ValueAnswer.AboveLimit(limit);
		};
	}

	/** A missing value of a round is {@code null} in the list. An error is no missing value, so it is the answer. */
	private static ValueAnswer listOf(List<KeptResult> rounds, Iterator<PathValue> found) {
		List<Object> list = new ArrayList<>(rounds.size());
		for (KeptResult round : rounds) {
			ValueAnswer answer = answerOf(round, found);
			switch (answer) {
				case Value(Object value, _) -> list.add(value);
				case Missing _ -> list.add(null);
				case ValueAnswer.AboveLimit _, ValueAnswer.SecretInRequest _ -> {
					return answer;
				}
			}
		}
		return new Value(list, false);
	}

}
