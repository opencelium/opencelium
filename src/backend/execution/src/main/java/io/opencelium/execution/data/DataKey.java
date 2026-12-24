package io.opencelium.execution.data;

import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.common.workflow.Alias;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.RoundSelector;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.RoundSelector.FixedRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * The data that a reference names, as the key of a map. 2 references to the same data have equal keys, also when only 1
 * of them permits a missing value.
 * <p>
 * An OpenCelium user can write many references with 1 hash code into a workflow. A {@link java.util.HashMap} still finds
 * a key in a short time then, but only because the keys have an order.
 *
 * @param source the data before the path, for example {@code createCI_1[0].RESPONSE_BODY}. No alias and no name of a
 *               global variable has a point or a bracket, so each source has its own text.
 * @param path   the place in the data
 */
record DataKey(String source, ReferencePath path) implements Comparable<DataKey> {

	/** The path of data without a place in it. */
	private static final ReferencePath FULL_VALUE = new ReferencePath("$", List.of());

	static DataKey of(WorkflowReference reference) {
		return switch (reference) {
			case NodeData data ->
				new DataKey(data.alias() + textOf(data.rounds()) + '.' + data.part(), data.path());
			case RoundElement element -> new DataKey(element.alias() + ".item", element.path());
			case RoundNumber number -> new DataKey(number.alias() + ".index", FULL_VALUE);
			case StartData data -> new DataKey(Alias.WEBHOOK + '.' + data.part(), data.path());
			case GlobalParam param -> new DataKey(Alias.GLOBAL + '.' + param.name(), param.path());
		};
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
		return bySource != 0 ? bySource : path.compareTo(other.path);
	}

	/** Nothing of the reference: a path can hold a credential, for example in a filter. */
	@Override
	public String toString() {
		return "DataKey[]";
	}

}
