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

import org.jspecify.annotations.Nullable;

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
import io.opencelium.execution.reference.WorkflowReference.NodeData;

/**
 * {@code rounds} goes from the outer LOOP to the inner one, and the first round is 0. The engine must also end a node
 * that does not execute, except in a LOOP that does not execute: a value stays until its last reader ends.
 */
public final class ExecutionData implements AutoCloseable {

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	private final Map<String, Map<String, String>> publicValues = new HashMap<>();

	private final ReadPlan plan;

	private final ResultReader results;

	private final KeptValues values;

	public ExecutionData(EvaluationThreads evaluations, RunStart start) {
		this.evaluations = Objects.requireNonNull(evaluations, "evaluations");
		this.limits = start.limits();
		// Not Map.copyOf: a user can choose names with 1 hash code, and only a HashMap stays fast then. 1 copy for each
		// map and not for each node: many nodes can have 1 connector with very many items.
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

	/** The caller must refuse a list with the secret mark, because the run keeps each element as a text. */
	public void loopStarted(String loop, List<Integer> rounds, List<?> items) {
		Objects.requireNonNull(items, "items");
		values.endReads(loop, rounds);
		List<PathValue> elements = new ArrayList<>(items.size());
		items.forEach(item -> elements.add(evaluations.jsonText(item, limits)));
		values.startLoop(loop, rounds, elements);
	}

	public void roundEnded(String loop, List<Integer> rounds) {
		values.endRound(loop, rounds);
	}

	public void loopEnded(String loop, List<Integer> rounds) {
		values.endLoop(loop, rounds);
	}

	public void nodeEnded(String alias, List<Integer> rounds, NodeRequest request, ReceivedResponse response) {
		Objects.requireNonNull(response, "response");
		endNode(alias, rounds, request, Optional.of(response), false);
	}

	public void nodeEndedWithoutResponse(String alias, List<Integer> rounds, NodeRequest request) {
		endNode(alias, rounds, request, Optional.empty(), true);
	}

	public void nodeFailedWithResponse(String alias, List<Integer> rounds, NodeRequest request,
			ReceivedResponse response) {
		Objects.requireNonNull(response, "response");
		endNode(alias, rounds, request, Optional.of(response), true);
	}

	/**
	 * The first request is 0. {@code response} is {@code null} when no later node can read one. The reads of the node end
	 * only with {@link #dividedNodeEnded}.
	 */
	public void requestEnded(String alias, List<Integer> rounds, int number, NodeRequest request,
			@Nullable ReceivedResponse response, boolean failed) {
		Objects.requireNonNull(request, "request");
		values.checkOpen(alias, rounds);
		Map<DataKey, NodeData> reads = values.readsOfARequest(alias, rounds, number);
		values.keepOfARequest(alias, rounds, number,
				results.read(reads, request, Optional.ofNullable(response), failed));
	}

	/** {@code requests} is the number of the requests with a result, because a failure can prevent the next ones. */
	public void dividedNodeEnded(String alias, List<Integer> rounds, int requests, boolean failed) {
		RequestPart none = new RequestPart.None();
		endNode(alias, rounds, new NodeRequest(none, none, none, none), Optional.empty(), failed);
		values.endRequests(alias, rounds, requests);
	}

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

	/** For a LOOP that does not execute, this also ends the nodes in it: the caller must not end them too. */
	public void readsEnded(String alias, List<Integer> rounds) {
		values.endReadsWithoutResult(alias, rounds);
	}

	@Override
	public void close() {
		values.close();
	}

	public RunValues viewOf(String reader, List<Integer> rounds) {
		Objects.requireNonNull(reader, "reader");
		values.checkNotClosed();
		List<Integer> ownRounds = List.copyOf(rounds);
		return question -> answerOf(reader, ownRounds, question);
	}

	/**
	 * 1 view for each element of the source list, in its order, without the elements of a round or of a request that gives
	 * none. Empty when the source list has no value: {@link #viewOf} then gives the reason for each element reference.
	 */
	public Optional<List<RunValues>> elementsOf(String reader, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	/** Only for tests: a text can be a credential. */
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

	private Optional<InvokerPath> pathInTheTexts(WorkflowReference reference, KeptResult kept, String reader,
			List<Integer> rounds) {
		return ResultReader.pathOf(PathSource.BODY, ResultReader.pathInTheText(reference, kept)
			.map(path -> path.inRound(loop -> plan.roundOf(loop, reader, rounds)))
			.orElse(ResultReader.FULL_VALUE));
	}

	private ValueAnswer answerOf(KeptResult kept, Optional<InvokerPath> path) {
		// 1 evaluation for all texts, because they have 1 time limit. Only 1 of the lists gets elements: the path of 1
		// reference has the number of a round or not.
		List<JsonText> texts = new ArrayList<>();
		List<KeptBody> parts = new ArrayList<>();
		addTexts(kept, texts, parts);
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

	private ValueAnswer answerOf(KeptResult kept, Iterator<PathValue> found, Optional<InvokerPath> path) {
		return switch (kept) {
			case Single(PathValue.NoPlace _) when path.filter(from -> !from.isDefinite()).isPresent() ->
				// A path that can name more than 1 place finds 0 values in a missing part, as in the full body.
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

	private ValueAnswer listOf(List<KeptResult> rounds, Iterator<PathValue> found, Optional<InvokerPath> path) {
		// Without a secret mark: a secret global variable is outside each LOOP, so no round has one.
		List<Object> list = new ArrayList<>(rounds.size());
		for (KeptResult round : rounds) {
			ValueAnswer answer = answerOf(round, found, path);
			switch (answer) {
				case Value(Object value, _) -> list.add(value);
				case Missing _ -> list.add(null);
				// An error is no missing value, so it must not become null.
				case ValueAnswer.AboveLimit _, ValueAnswer.SecretInRequest _ -> {
					return answer;
				}
			}
		}
		return new Value(list, false);
	}

}
