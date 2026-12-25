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

/**
 * The data that a reference names, or the value that a run keeps for it, as the key of a map. 2 references to the same data
 * have equal keys, also when only 1 of them permits a missing value.
 * <p>
 * A run keeps the value of a reference itself. But the value of a path with the number of a round is another one in each
 * round, so the run keeps 1 value for all rounds: the one at the {@link ReferencePath#definitePart()} of the path. All paths
 * with the same definite part have 1 key.
 * <p>
 * An OpenCelium user can write many references with 1 hash code into a workflow. A {@link java.util.HashMap} still finds
 * a key in a short time then, but only because the keys have an order.
 *
 * @param source    the data before the path, for example {@code createCI_1[0].RESPONSE_BODY}. No alias and no name of a
 *                  global variable has a point or a bracket, so each source has its own text.
 * @param path      the place in the data
 * @param forRounds the value is the one at the definite part of paths with the number of a round
 */
record DataKey(String source, ReferencePath path, boolean forRounds) implements Comparable<DataKey> {

	/** The path of data without a place in it. */
	private static final ReferencePath FULL_VALUE = new ReferencePath("$", List.of());

	/** @return the key of the data that the reference names */
	static DataKey of(WorkflowReference reference) {
		return switch (reference) {
			case NodeData data ->
				new DataKey(data.alias() + textOf(data.rounds()) + '.' + data.part(), data.path(), false);
			case ScriptResult result ->
				new DataKey(result.alias() + textOf(result.rounds()) + ".result", result.path(), false);
			case RoundElement element -> new DataKey(element.alias() + ".item", element.path(), false);
			case RoundNumber number -> new DataKey(number.alias() + ".index", FULL_VALUE, false);
			case StartData data -> new DataKey(Alias.WEBHOOK + '.' + data.part(), data.path(), false);
			case GlobalParam param -> new DataKey(Alias.GLOBAL + '.' + param.name(), param.path(), false);
		};
	}

	/** @return the key of the value that the run keeps for a reference to a node, to the start data or to a global variable */
	static DataKey ofKeptValue(WorkflowReference reference) {
		DataKey key = of(reference);
		return pathWithARound(reference).map(path -> new DataKey(key.source(), path.definitePart(), true)).orElse(key);
	}

	/**
	 * Gives the path of a reference whose value is another one in each round. The headers have no array, so a path to them
	 * finds the same with each number of a round.
	 *
	 * @param reference a reference to a node, to the start data or to a global variable
	 * @return the path when it has the number of a round and does not read the headers; else empty
	 */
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

	@Override
	public int compareTo(DataKey other) {
		int bySource = source.compareTo(other.source);
		int byPath = bySource != 0 ? bySource : path.compareTo(other.path);
		return byPath != 0 ? byPath : Boolean.compare(forRounds, other.forRounds);
	}

	/** Nothing of the reference: a path can hold a credential, for example in a filter. */
	@Override
	public String toString() {
		return "DataKey[]";
	}

}
