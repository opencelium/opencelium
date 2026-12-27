package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.SecretVariable;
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
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.PathSource;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * Keeps the values that the nodes of 1 run read, and gives a node the value of each of its references and of each item of
 * its connector. The values are from the requests and the responses of other nodes, from the results of the script nodes,
 * from the lists of the LOOPs, and from the start of the run. The engine makes it with the data of the start, and it writes
 * the end of each node, of each round and of each LOOP 1 time. The values can be credentials, so no text form, no reason
 * and no error message shows one.
 * <p>
 * When a node ends, the run evaluates each reference of a later node to its request, to its response or to the result of its
 * script. It keeps only the values that it finds, as JSON texts, and nothing else of them. A path with the number of a
 * round in a bracket has another value in each round, so the run keeps 1 value for all rounds, and it evaluates the rest of
 * the path when a node asks. This is the value at the definite part of the path before that number, for example the list at
 * {@code $.result} for <code>$.result[{#loop_1.index}].id</code>. It is the full body only when the path has no such part,
 * or when a filter of the path reads the root. In the same way, the run evaluates each reference to the start data and to a
 * global variable that is not secret 1 time, at its start. So a later change of these data changes no answer, and a
 * question does not read a large body of the start data again.
 * <p>
 * The request of a node can fail in a run that continues. A later node then still reads the values of the request, and the
 * ones of the response when the engine permits it. It can also read if the request failed.
 * <p>
 * While the memory of the evaluations has space, 1 parse is sufficient for all paths to the large body of a response when
 * its node ends, for all paths to the large body of the start data at the start, and for all rounds that read 1 large kept
 * value. The last reader of the value gives this memory back.
 * <p>
 * The run keeps no plaintext of a secret global variable. It has the operation of the engine that gives the plaintext. For
 * each question, it calls the operation and evaluates the path of the reference in the plaintext, and it makes no JSON
 * text of it. Each value from it has the secret mark. An operation that fails or gives no text is an error of the engine.
 * The run also keeps nothing of a part of a request that got such a value: each reference to that part gives an error,
 * also to a place in it without the secret.
 * <p>
 * A value stays until the reads of its last reader end, and it does not change in that time. A reference without a value,
 * or above a limit, has no effect until a node asks for it. A second end of a node, a question after the end of the node
 * that asks, and a question with a reference that the start did not name are errors of the engine: the value can be
 * deleted, so a missing value would be a wrong answer.
 * <p>
 * A node in a LOOP reads the element of its own round, and the results that other nodes have in that round. For a node
 * after the LOOP, the run keeps the result of each round that the reference can select. A value from outside the LOOP
 * stays until the LOOP ends, because each round can read it.
 * <p>
 * An item is the text of a public item of the connector of the node that asks. The run knows only the items from its
 * start, so each other item is a missing value. A text of the run that looks like a placeholder or like a reference is
 * only data, and it stays that text.
 * <p>
 * In each operation, the rounds of a node are the numbers of the current round of each LOOP around it, from the outer
 * LOOP to the inner LOOP. They are empty when no LOOP is around it, and the first round of a LOOP is 0. A wrong number of
 * rounds, or a node that the order does not name, gives an {@link IllegalArgumentException}. A round that has ended or
 * that the LOOP does not have gives an {@link IllegalStateException}.
 * <p>
 * The nodes of parallel branches and of parallel rounds end and ask at the same time on different threads, and the class
 * is safe for that. An evaluation can be long, and no other node of the run waits for its end, except a node that needs the
 * parse of the same value.
 */
public final class ExecutionData implements AutoCloseable {

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	/**
	 * The text of each public item, by the alias of the node with the connector and then by the name of the item. The nodes
	 * with 1 connector share 1 map.
	 */
	private final Map<String, Map<String, String>> publicValues = new HashMap<>();

	private final ReadPlan plan;

	private final ResultReader results;

	private final KeptValues values;

	/**
	 * Starts a run, and evaluates each reference to the start data and to a global variable that is not secret. A value
	 * above a limit has no effect until a node asks for it. After that, the run holds no object of the caller except the
	 * operations of the secret global variables that a node reads.
	 *
	 * @param evaluations evaluates the path of each reference
	 * @param start       all data of the run from its start
	 * @throws IllegalArgumentException                   when the order of the workflow does not name a node of the
	 *                                                    references
	 * @throws java.util.concurrent.CancellationException when the thread is interrupted while the run evaluates a path,
	 *                                                    because the run is cancelled. The thread keeps its interrupt
	 *                                                    flag, and the exception shows no value.
	 */
	public ExecutionData(EvaluationThreads evaluations, RunStart start) {
		this.evaluations = Objects.requireNonNull(evaluations, "evaluations");
		this.limits = start.limits();
		// 1 copy for each map of the start and not for each node: many nodes can have 1 connector with very many items. An
		// OpenCelium user can choose names with 1 hash code, and a map of Map.copyOf finds such a name in a long time.
		Map<Map<String, String>, Map<String, String>> copies = new IdentityHashMap<>();
		start.publicValues()
			.forEach((alias, texts) -> publicValues.put(alias,
					copies.computeIfAbsent(texts, ofTheConnector -> new HashMap<>(ofTheConnector))));
		this.plan = new ReadPlan(start.order(), start.references());
		this.results = new ResultReader(evaluations, limits);
		this.values = new KeptValues(plan);
		values.keepFromStart(resultsOf(start));
	}

	private Map<DataKey, KeptResult> resultsOf(RunStart start) {
		Map<DataKey, KeptResult> found = results.read(plan.startData(), start.webhook());
		plan.globalVariables()
			.forEach(param -> found.put(DataKey.ofKeptValue(param),
					results.read(param, start.globalVariables(), start.secretVariables())));
		return found;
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
	 *               0 rounds. A value with the secret mark is not permitted as the list: the run keeps each element as a
	 *               text, so the caller refuses such a list before this call.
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
	 * Ends the reads of a node whose request was correct in its current rounds, and keeps the values of its request and of
	 * the response that other nodes can still read.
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
		Objects.requireNonNull(response, "response");
		endNode(alias, rounds, request, Optional.of(response), false);
	}

	/**
	 * Ends the reads of a node whose request failed in its current rounds without a response that another node can read, for
	 * example at a time limit or in the second page of a list. Keeps the values of the request that other nodes can still
	 * read. Each part of the response is then a missing value, as for a node that did not execute.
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
		endNode(alias, rounds, request, Optional.empty(), true);
	}

	/**
	 * Ends the reads of a node whose request failed in its current rounds, although it got a full response, for example with
	 * the status code 404. Keeps the values of its request and of the response that other nodes can still read.
	 *
	 * @param alias    the alias of the node
	 * @param rounds   the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *                 empty when no LOOP is around it
	 * @param request  the request that the node sent
	 * @param response the full response that the node got
	 * @throws IllegalStateException                      when the node has ended in these rounds, or when the round has
	 *                                                    ended. The first result stays.
	 * @throws java.util.concurrent.CancellationException as {@link #nodeEnded} throws it
	 */
	public void nodeFailedWithResponse(String alias, List<Integer> rounds, NodeRequest request,
			ReceivedResponse response) {
		Objects.requireNonNull(response, "response");
		endNode(alias, rounds, request, Optional.of(response), true);
	}

	/**
	 * A script node ended with a result. The reads of the node have ended too. The later nodes read the result as a JSON
	 * body, with the limits of a body.
	 *
	 * @param alias  the alias of the script node
	 * @param rounds the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it
	 * @param result the result as a JSON text
	 * @throws IllegalStateException                      when the node has ended in these rounds, or when the round has
	 *                                                    ended. The first result stays.
	 * @throws java.util.concurrent.CancellationException as {@link #nodeEnded} throws it
	 */
	public void scriptEnded(String alias, List<Integer> rounds, String result) {
		Objects.requireNonNull(result, "result");
		values.endReads(alias, rounds);
		values.keep(alias, rounds, results.read(values.readsOfScript(alias, rounds), result));
	}

	private void endNode(String alias, List<Integer> rounds, NodeRequest request,
			Optional<ReceivedResponse> response, boolean failed) {
		Objects.requireNonNull(request, "request");
		values.endReads(alias, rounds);
		values.keep(alias, rounds, results.read(values.readsOf(alias, rounds), request, response, failed));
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
	 * Ends the run, also a run that stops before its last reader ends. The run then has no kept value and no memory of the
	 * evaluations. The engine calls it after its last node, so each other operation and each question after it is an error
	 * of the engine, and gives an {@link IllegalStateException}: a missing value would be a wrong answer. An operation or a
	 * question that started before it ends without an exception, gives its memory back, and leaves no kept value. A second
	 * call has no effect.
	 */
	@Override
	public void close() {
		values.close();
	}

	/**
	 * @param reader the alias of the node with the references
	 * @param rounds the number of the current round of each LOOP around the node, from the outer LOOP to the inner LOOP;
	 *               empty when no LOOP is around it
	 * @return the values that this node reads in these rounds, until the end of its reads
	 */
	public RunValues viewOf(String reader, List<Integer> rounds) {
		Objects.requireNonNull(reader, "reader");
		values.checkNotClosed();
		List<Integer> ownRounds = List.copyOf(rounds);
		return question -> answerOf(reader, ownRounds, question);
	}

	/**
	 * Shows a test what the run holds. The engine asks only through {@link #viewOf}. A text can be a credential, so no
	 * log line shows it.
	 *
	 * @return a copy with the compact JSON text of each value that the run holds, for example {@code 4711}. Each element
	 *         of a LOOP is a text of its own until the end of its round, also when no node reads it. For a path with the
	 *         number of a round, the text is the value at the definite part of the path before that number, and all paths
	 *         with the same definite part have 1 text. The items of the connectors are not in the set. The set is the
	 *         content of the store without a look at the readers, so a value that no node can read again is in it until the
	 *         run deletes the value. 2 equal values, for example of 2 rounds, are 1 text. A missing value, an error, the
	 *         number of the rounds and a secret global variable have no text.
	 */
	Set<String> keptValues() {
		return values.texts();
	}

	private ValueAnswer answerOf(String reader, List<Integer> rounds, ValueQuestion question) {
		return switch (question) {
			case ReferenceValue(WorkflowReference reference) -> {
				KeptResult kept = values.read(reader, rounds, reference);
				yield answerOf(kept, pathInTheTexts(reference, kept, reader, rounds));
			}
			case ItemValue(String item) -> {
				values.checkOpen(reader, rounds);
				String text = publicValues.getOrDefault(reader, Map.of()).get(item);
				yield text == null ? new Missing(MissingReason.NO_ITEM) : new Value(text, false);
			}
		};
	}

	/**
	 * @return the path that gives the value of the reference from each kept text, or in the plaintext of a secret; empty when
	 *         it is too long
	 */
	private Optional<InvokerPath> pathInTheTexts(WorkflowReference reference, KeptResult kept, String reader,
			List<Integer> rounds) {
		return ResultReader.pathOf(PathSource.BODY, ResultReader.pathInTheText(reference, kept)
			.map(path -> path.inRound(loop -> plan.roundOf(loop, reader, rounds)))
			.orElse(ResultReader.FULL_VALUE));
	}

	/** Evaluates the path in all texts of the answer together, because they have 1 time limit. */
	private ValueAnswer answerOf(KeptResult kept, Optional<InvokerPath> path) {
		List<JsonText> texts = new ArrayList<>();
		List<KeptBody> parts = new ArrayList<>();
		addTexts(kept, texts, parts);
		// The path of 1 reference has the number of a round or not, so only 1 of the lists has an element.
		List<PathValue> found = path
			.map(inText -> parts.isEmpty() ? evaluations.values(inText, texts, limits)
					: evaluations.valuesIn(inText, parts, limits))
			.orElseGet(() -> Collections.nCopies(texts.size() + parts.size(), new PathValue.NoPlace()));
		return answerOf(kept, found.iterator(), path);
	}

	private static void addTexts(KeptResult kept, List<JsonText> texts, List<KeptBody> parts) {
		switch (kept) {
			case Single(JsonText text) -> texts.add(text);
			case DefinitePart(_, KeptBody part) -> parts.add(part);
			case Single _, None _, SecretVariable _, SecretPart _ -> {
			}
			case EachRound(List<KeptResult> rounds) -> rounds.forEach(round -> addTexts(round, texts, parts));
		}
	}

	/**
	 * @param found the result of the path in each text or in each part of {@link #addTexts}, in the same order
	 * @param path  the path, for the plaintext of a secret global variable, which the run gets only here, and for a definite
	 *              part without a value
	 */
	private ValueAnswer answerOf(KeptResult kept, Iterator<PathValue> found, Optional<InvokerPath> path) {
		return switch (kept) {
			case Single(PathValue.NoPlace _) when path.filter(from -> !from.isDefinite()).isPresent() ->
				// The definite part has no value. A path that can name more than 1 place then finds 0 values, as in the body.
				new Value(List.of(), false);
			case Single(PathValue result) -> answerOf(result, found);
			case DefinitePart _ -> answerOf(found.next(), found);
			case None(MissingReason reason) -> new Missing(reason);
			case SecretVariable(Supplier<String> plaintext) ->
				withSecretMark(answerOf(results.valueInPlaintext(plaintext, path), found));
			case SecretPart _ -> new ValueAnswer.SecretInRequest();
			case EachRound(List<KeptResult> rounds) -> listOf(rounds, found, path);
		};
	}

	/** A missing value and an error hold no value, so they have no mark. */
	private static ValueAnswer withSecretMark(ValueAnswer answer) {
		return answer instanceof Value(Object value, _) ? new Value(value, true) : answer;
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

	/**
	 * A missing value of a round is {@code null} in the list. An error is no missing value, so it is the answer. No round
	 * has a secret global variable, because these variables are outside each LOOP. So the list has no secret mark.
	 */
	private ValueAnswer listOf(List<KeptResult> rounds, Iterator<PathValue> found, Optional<InvokerPath> path) {
		List<Object> list = new ArrayList<>(rounds.size());
		for (KeptResult round : rounds) {
			ValueAnswer answer = answerOf(round, found, path);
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
