package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.data.KeptResult.DefinitePart;
import io.opencelium.execution.data.KeptResult.EachElement;
import io.opencelium.execution.data.KeptResult.EachRound;
import io.opencelium.execution.data.KeptResult.None;
import io.opencelium.execution.data.KeptResult.SecretPart;
import io.opencelium.execution.data.KeptResult.SecretVariable;
import io.opencelium.execution.data.KeptResult.Single;
import io.opencelium.execution.ocel.ElementViews;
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
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;

/**
 * {@code rounds} goes from the outer LOOP to the inner one, and the first round is 0. The engine must also end a node
 * that does not execute, except in a LOOP that does not execute: a value stays until its last reader ends.
 */
public final class ExecutionData implements AutoCloseable {

	private static final KeptResult NOT_FAILED = new Single(new JsonText(Boolean.toString(false)));

	private final EvaluationThreads evaluations;

	private final PathLimits limits;

	private final Map<String, Map<String, String>> publicValues = new HashMap<>();

	private final Map<String, List<WorkflowReference>> elementReferences;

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
		this.elementReferences = start.elementReferences();
		this.plan = new ReadPlan(start.order(), start.references(), elementReferences);
		this.results = new ResultReader(evaluations, limits);
		this.values = new KeptValues(plan);
		values.keepFromStart(resultsOf(start));
	}

	private Map<DataKey, KeptResult> resultsOf(RunStart start) {
		Map<DataKey, KeptResult> found = results.read(plan.startData(), start.webhook());
		plan.globalVariables()
			.forEach((key, param) -> found.put(key, results.read(param, key.byElement(), start.globalVariables(),
					start.secretVariables())));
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

	/**
	 * For a node that an earlier process of the run ended: its reads end, and the run keeps each value that
	 * {@link #textsToSave} gave then.
	 */
	public void nodeRestored(String alias, List<Integer> rounds, Stream<SavedText> saved) {
		values.endReads(alias, rounds);
		restore(alias, rounds, saved);
	}

	/** After {@link #nodeRestored} of a node with a divided list, as {@link #dividedNodeEnded} does. */
	public void requestsRestored(String alias, List<Integer> rounds, int requests) {
		values.endRequests(alias, rounds, requests);
	}

	/**
	 * For a LOOP that an earlier process of the run started and did not end: it starts with the list that
	 * {@link #listToSave} gave then.
	 */
	public void loopContinued(String loop, List<Integer> rounds, SavedText list) {
		values.endReads(loop, rounds);
		values.startLoop(loop, rounds, SavedResult.elementsOf(list));
	}

	/**
	 * For a node with a divided list that continues: the run keeps each value that {@link #textsOfARequest} gave for the
	 * requests of an earlier process. The reads of the node end only with its end.
	 */
	public void requestsContinued(String alias, List<Integer> rounds, Stream<SavedText> saved) {
		restore(alias, rounds, saved);
	}

	/**
	 * For a node that continues after a lost request: it failed without a response, and the run keeps each value that
	 * {@link #requestTextsToSave} gave before the request went out.
	 */
	public void nodeLost(String alias, List<Integer> rounds, Stream<SavedText> request) {
		RequestPart none = new RequestPart.None();
		values.endReads(alias, rounds);
		values.keep(alias, rounds, results.read(readsOf(alias, rounds, false), new NodeRequest(none, none, none, none),
				Optional.empty(), true));
		restore(alias, rounds, request);
	}

	private void restore(String alias, List<Integer> rounds, Stream<SavedText> saved) {
		saved.forEach(text -> values.restore(alias, rounds, SavedResult.valueOf(text, evaluations::keep)));
	}

	private Map<DataKey, NodeData> readsOf(String alias, List<Integer> rounds, boolean ofTheRequest) {
		Map<DataKey, NodeData> reads = new HashMap<>(values.readsOf(alias, rounds));
		reads.values().removeIf(data -> isOfTheRequest(data) != ofTheRequest);
		return reads;
	}

	private static boolean isOfTheRequest(NodeData data) {
		return switch (data.part()) {
			case REQUEST_PATH, REQUEST_QUERY, REQUEST_HEADER, REQUEST_BODY -> true;
			case RESPONSE_STATUS, RESPONSE_HEADER, RESPONSE_BODY, FAILED -> false;
		};
	}

	/** For a LOOP that an earlier process of the run ended: no later node reads its elements. */
	public void loopRestored(String loop, List<Integer> rounds, int number) {
		values.endReads(loop, rounds);
		values.startLoop(loop, rounds, Collections.nCopies(number, new JsonText("null")));
	}

	/**
	 * The values that the run keeps from the node after its end, so that the caller can save them. A stream, so that only
	 * 1 text is in the memory before the caller encrypts it.
	 */
	public Stream<SavedText> textsToSave(String alias, List<Integer> rounds) {
		return values.keptOf(alias, rounds).stream().map(SavedResult::of);
	}

	/** As {@link #textsToSave}, for the values of 1 request of a divided list after {@link #requestEnded}. */
	public Stream<SavedText> textsOfARequest(String alias, List<Integer> rounds, int number) {
		return values.keptOfARequest(alias, rounds, number).stream().map(SavedResult::of);
	}

	/**
	 * What the later nodes read from the request of a node that did not end, so that the caller can save it: the request
	 * can get lost. The run keeps nothing of it here.
	 */
	public List<SavedText> requestTextsToSave(String alias, List<Integer> rounds, NodeRequest request) {
		Map<DataKey, KeptResult> found = results.read(readsOf(alias, rounds, true), request, Optional.empty(), false);
		try {
			return values.asKept(alias, rounds, found).stream().map(SavedResult::of).toList();
		}
		finally {
			found.values().forEach(SelectedResults::close);
		}
	}

	/** The elements of a LOOP that has started, so that the caller can save them. */
	public Optional<SavedText> listToSave(String loop, List<Integer> rounds) {
		return values.elementsOfTheList(loop, rounds).map(elements -> SavedResult.ofTheList(loop, rounds, elements));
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

	/** A round or a request that gives no element has no view. */
	public ElementViews elementsOf(String reader, List<Integer> rounds) {
		Objects.requireNonNull(reader, "reader");
		values.checkNotClosed();
		List<Integer> ownRounds = List.copyOf(rounds);
		values.checkOpen(reader, ownRounds);
		// In the order of the element form, so that each run gives the same error first.
		Map<DataKey, ElementList> lists = new LinkedHashMap<>();
		// Only these decide about a round, and not a failed that the element form has as a value of its own.
		Set<DataKey> failedOfRounds = new HashSet<>();
		List<ElementList> scriptResults = new ArrayList<>();
		for (WorkflowReference reference : elementReferences.getOrDefault(reader, List.of())) {
			DataKey key = DataKey.of(reference);
			// Only 1 time for each key: a node can name 1 reference very often.
			if (lists.containsKey(key) || !plan.hasASourceList(reader, reference)) {
				continue;
			}
			ElementList list = elementListOf(reader, ownRounds, reference);
			lists.put(key, list);
			plan.failedOf(reader, reference).map(DataKey::of).ifPresent(failedOfRounds::add);
			if (reference instanceof ScriptResult && list.result() instanceof EachRound) {
				scriptResults.add(list);
			}
		}
		OptionalInt elements = lists.values()
			.stream()
			.map(ElementList::size)
			.filter(OptionalInt::isPresent)
			.findFirst()
			.orElse(OptionalInt.empty());
		Optional<ElementList> error = lists.values().stream().filter(ElementList::isAnError).findFirst();
		if (error.isPresent() || elements.isEmpty()) {
			return new ElementViews.WithoutAList(viewWith(reader, ownRounds, lists, list -> {
				// A reference that has its list gives the error of the other one, because the node has no element.
				ElementList answered = list.size().isPresent() ? error.orElseThrow() : list;
				return answerOf(answered.result(), answered.path());
			}), reference -> lists.get(DataKey.of(reference)) instanceof ElementList list && list.isAnError());
		}
		List<ElementList> failedFlags = lists.entrySet()
			.stream()
			.filter(entry -> failedOfRounds.contains(entry.getKey()) && entry.getValue().result() instanceof EachRound)
			.map(Map.Entry::getValue)
			.toList();
		return new ElementViews.OfEachElement(IntStream.range(0, elements.getAsInt())
			.filter(element -> gives(element, failedFlags, scriptResults))
			.mapToObj(element -> viewWith(reader, ownRounds, lists, list -> answerOf(list.at(element), list.path())))
			.toList());
	}

	private ElementList elementListOf(String reader, List<Integer> rounds, WorkflowReference reference) {
		KeptResult kept = plan.keepsElementByElement(reader, reference)
				? values.readElements(reader, rounds, reference) : values.read(reader, rounds, reference);
		KeptResult result = switch (kept) {
			// A path with the number of a round, which only the reader gives.
			case DefinitePart(_, KeptBody part) ->
				results.elementsIn(part, inTheRounds(reference, kept, reader, rounds));
			case Single(JsonText item) when reference instanceof RoundElement -> {
				try (KeptBody body = evaluations.keep(item)) {
					yield results.elementsIn(body, inTheRounds(reference, kept, reader, rounds));
				}
			}
			case Single _, EachRound _, EachElement _, None _, SecretVariable _, SecretPart _ -> kept;
		};
		// A round gives each element the value of the path in it, so only a round keeps the path of the reference.
		Optional<InvokerPath> path = result instanceof EachRound || result instanceof SecretVariable
				? pathInTheTexts(reference, result, reader, rounds)
				: ResultReader.pathOf(PathSource.BODY, ResultReader.FULL_VALUE);
		return new ElementList(result, path);
	}

	private String inTheRounds(WorkflowReference reference, KeptResult kept, String reader, List<Integer> rounds) {
		return ResultReader.pathInTheText(reference, kept)
			.orElseThrow()
			.inRound(loop -> plan.roundOf(loop, reader, rounds));
	}

	/**
	 * A round or a request gives no element when each node that the element form reads in it failed or did not execute.
	 */
	private static boolean gives(int element, List<ElementList> failedFlags, List<ElementList> scriptResults) {
		if (failedFlags.isEmpty() && scriptResults.isEmpty()) {
			return true;
		}
		return failedFlags.stream().anyMatch(list -> hasAny(list.at(element), NOT_FAILED::equals))
				|| scriptResults.stream()
					.anyMatch(list -> hasAny(list.at(element), result -> !(result instanceof None)));
	}

	private static boolean hasAny(KeptResult result, Predicate<KeptResult> test) {
		return result instanceof EachRound(List<KeptResult> rounds)
				? rounds.stream().anyMatch(round -> hasAny(round, test)) : test.test(result);
	}

	/** A reference with a source list gets its answer from {@code ofTheList}, and each other one as in a view. */
	private RunValues viewWith(String reader, List<Integer> rounds, Map<DataKey, ElementList> lists,
			Function<ElementList, ValueAnswer> ofTheList) {
		return question -> {
			if (question instanceof ReferenceValue(WorkflowReference reference)) {
				ElementList list = lists.get(DataKey.of(reference));
				if (list != null) {
					values.checkOpen(reader, rounds);
					return ofTheList.apply(list);
				}
			}
			return answerOf(reader, rounds, question);
		};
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
			case Single _, EachElement _, None _, SecretVariable _, SecretPart _ -> {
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
			case EachElement _ ->
				throw new IllegalStateException("Only a view of 1 element reads the values element by element.");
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

	/**
	 * The result of 1 reference with a source list: 1 entry for each element, or the result that says why the list has no
	 * value. {@code path} is the path in an entry.
	 */
	private record ElementList(KeptResult result, Optional<InvokerPath> path) {

		OptionalInt size() {
			return switch (result) {
				case EachRound(List<KeptResult> rounds) -> OptionalInt.of(rounds.size());
				case EachElement(List<PathValue> values) -> OptionalInt.of(values.size());
				// A path to a list finds 0 elements in a missing part, as in the full value.
				case Single(PathValue.NoPlace _) -> OptionalInt.of(0);
				case Single _, DefinitePart _, None _, SecretVariable _, SecretPart _ -> OptionalInt.empty();
			};
		}

		/** A read that gave no list for a limit or for a secret, which is more than a missing value. */
		boolean isAnError() {
			return result instanceof Single(PathValue.AboveLimit _) || result instanceof SecretPart;
		}

		KeptResult at(int element) {
			return switch (result) {
				case EachRound(List<KeptResult> rounds) -> rounds.get(element);
				case EachElement(List<PathValue> values) -> new Single(values.get(element));
				case Single _, DefinitePart _, None _, SecretVariable _, SecretPart _ -> result;
			};
		}

	}

}
