package io.opencelium.execution.data;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.reference.NodePart;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.RoundSelector;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.RoundSelector.FixedRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;
import io.opencelium.execution.reference.StartPart;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/** No alias and no name of a global variable has a point or a bracket, so each source has its own text. */
record DataKey(String source, ReferencePath path, boolean forRounds,
		boolean selectsARequest) implements Comparable<DataKey> {

	private static final ReferencePath FULL_VALUE = new ReferencePath("$", List.of());

	static DataKey of(WorkflowReference reference) {
		return switch (reference) {
			case NodeData data ->
				new DataKey(data.alias() + textOf(data.rounds()) + '.' + data.part(), data.path(), false, false);
			case ScriptResult result ->
				new DataKey(result.alias() + textOf(result.rounds()) + ".result", result.path(), false, false);
			case RoundElement element -> new DataKey(element.alias() + ".item", element.path(), false, false);
			case RoundNumber number -> new DataKey(number.alias() + ".index", FULL_VALUE, false, false);
			case StartData data -> new DataKey(Alias.WEBHOOK + '.' + data.part(), data.path(), false, false);
			case GlobalParam param -> new DataKey(Alias.GLOBAL + '.' + param.name(), param.path(), false, false);
		};
	}

	static DataKey ofKeptValue(WorkflowReference reference) {
		DataKey key = of(reference);
		// true, because the run keeps this value in another form than the one of a reference with the same path.
		return pathWithARound(reference).map(path -> new DataKey(key.source(), path.definitePart(), true, false))
			.orElse(key);
	}

	DataKey forARequest() {
		return new DataKey(source, path, forRounds, true);
	}

	/** The headers have no array, so a path to them finds the same with each number of a round. */
	static Optional<ReferencePath> pathWithARound(WorkflowReference reference) {
		ReferencePath path = switch (reference) {
			case NodeData data when data.part() == NodePart.REQUEST_HEADER || data.part() == NodePart.RESPONSE_HEADER ->
				FULL_VALUE;
			case NodeData data -> data.path();
			case ScriptResult result -> result.path();
			case StartData data when data.part() == StartPart.HEADER -> FULL_VALUE;
			case StartData data -> data.path();
			case GlobalParam param -> param.path();
			case RoundElement _, RoundNumber _ -> FULL_VALUE;
		};
		return Optional.of(path).filter(ofReference -> !ofReference.indexLoops().isEmpty());
	}

	private static String textOf(List<RoundSelector> rounds) {
		return rounds.stream().map(DataKey::textOf).collect(Collectors.joining());
	}

	private static String textOf(RoundSelector round) {
		return switch (round) {
			case EachRound _ -> "[*]";
			case FixedRound(int number) -> "[" + number + "]";
			case SameRound(String loop) -> "[" + loop + "]";
		};
	}

	/** A user can write many references with 1 hash code: only the order of the keys then keeps a map fast. */
	@Override
	public int compareTo(DataKey other) {
		int bySource = source.compareTo(other.source);
		int byPath = bySource != 0 ? bySource : path.compareTo(other.path);
		int byRounds = byPath != 0 ? byPath : Boolean.compare(forRounds, other.forRounds);
		return byRounds != 0 ? byRounds : Boolean.compare(selectsARequest, other.selectsARequest);
	}

	/** Nothing of the reference: a path can hold a credential, for example in a filter. */
	@Override
	public String toString() {
		return "DataKey[]";
	}

}
