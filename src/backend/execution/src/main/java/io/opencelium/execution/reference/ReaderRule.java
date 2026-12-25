package io.opencelium.execution.reference;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.RoundSelector.FixedRound;
import io.opencelium.execution.reference.RoundSelector.SameRound;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/**
 * The rule for the reader of a reference: it says which nodes and which rounds a node can read, from the order of 1
 * workflow. The reader is the node with the reference.
 * <p>
 * A workflow can have many nodes and many references, so the rule goes through the order only 1 time, when it is made.
 * An examination then goes only through the blocks around the reader and around the node.
 */
public final class ReaderRule {

	/**
	 * An HTTP client can choose many aliases with 1 hash code. A {@link HashSet} still finds an alias in a short time,
	 * and the set of {@link Set#copyOf} does not.
	 */
	private final Set<String> aliases;

	/** The place of each node that the order names, by alias. */
	private final Map<String, Place> places = new HashMap<>();

	private ReaderRule(Set<String> aliases) {
		this.aliases = new HashSet<>(aliases);
	}

	/**
	 * The order can break its own rules, because the check of a workflow names each error of it: it can name an alias 2
	 * times, and then the first entry is the place of the node. It can also not name a node.
	 *
	 * @param aliases the aliases of the nodes of the workflow
	 * @param order   the order of the workflow
	 */
	public static ReaderRule of(Set<String> aliases, List<OrderEntry> order) {
		ReaderRule rule = new ReaderRule(aliases);
		rule.addPlaces(order, null, 0);
		return rule;
	}

	/**
	 * Examines a reference, and also each index in its round selectors and in the brackets of its path, which is a
	 * reference to the number of a round. The start data and a Global Param have no rule for the reader.
	 *
	 * @param reader    the alias of the node with the reference
	 * @param reference a reference of that node
	 * @return the reasons why the reader cannot read the data; empty when it can read them. When the order does not name
	 *         the reader or the node, the place gives no reason, because the order has the error.
	 */
	public Set<ReaderError> examine(String reader, WorkflowReference reference) {
		Set<ReaderError> errors = EnumSet.noneOf(ReaderError.class);
		Place place = places.get(reader);
		Optional<ReaderError> ofTheNode = switch (reference) {
			case NodeData data ->
				errorOfTheNode(data.alias(), data.rounds(), OrderEntry.Step.class, ReaderError.NO_REQUEST, place);
			case ScriptResult result ->
				errorOfTheNode(result.alias(), result.rounds(), OrderEntry.Script.class, ReaderError.NO_RESULT, place);
			case RoundElement _, RoundNumber _, StartData _, GlobalParam _ -> Optional.empty();
		};
		ofTheNode.ifPresent(errors::add);
		loopsOf(reference).forEach(loop -> errorOfTheLoop(loop, place).ifPresent(errors::add));
		return errors;
	}

	/** @return the alias of each LOOP whose current round the reference reads */
	private static Stream<String> loopsOf(WorkflowReference reference) {
		return switch (reference) {
			case NodeData data -> loopsOf(data.rounds(), data.path());
			case ScriptResult result -> loopsOf(result.rounds(), result.path());
			case RoundElement element ->
				Stream.concat(Stream.of(element.alias()), element.path().indexLoops().stream());
			case RoundNumber number -> Stream.of(number.alias());
			case StartData data -> data.path().indexLoops().stream();
			case GlobalParam param -> param.path().indexLoops().stream();
		};
	}

	private static Stream<String> loopsOf(List<RoundSelector> rounds, ReferencePath path) {
		return Stream.concat(rounds.stream().flatMap(ReaderRule::loopOf), path.indexLoops().stream());
	}

	private static Stream<String> loopOf(RoundSelector round) {
		return switch (round) {
			case SameRound same -> Stream.of(same.loop());
			case EachRound _, FixedRound _ -> Stream.empty();
		};
	}

	/**
	 * @param alias         the alias of the node with the data
	 * @param rounds        the round selectors of the reference
	 * @param kind          the kind of the entries whose nodes have such data
	 * @param ofAnotherKind the error for a node with an entry of another kind
	 * @param reader        the place of the reader; {@code null} when the order does not name it
	 */
	private Optional<ReaderError> errorOfTheNode(String alias, List<RoundSelector> rounds,
			Class<? extends OrderEntry> kind, ReaderError ofAnotherKind, Place reader) {
		if (!aliases.contains(alias)) {
			return Optional.of(ReaderError.UNKNOWN_NODE);
		}
		Place node = places.get(alias);
		if (node != null && !kind.isInstance(node.entry())) {
			return Optional.of(ofAnotherKind);
		}
		return node == null || reader == null ? Optional.empty() : errorOfThePlace(node, reader, rounds.size());
	}

	/**
	 * Goes from the 2 places to the block that is around both, or to the top of the order. There, the reader is after
	 * the node only in the same list and at a later index. Each LOOP on the way from the node is around the node only.
	 */
	private static Optional<ReaderError> errorOfThePlace(Place node, Place reader, int rounds) {
		Place ofNode = node;
		Place ofReader = reader;
		int loops = 0;
		while (ofNode.block() != ofReader.block()) {
			if (ofNode.level() >= ofReader.level()) {
				ofNode = ofNode.block();
				loops += ofNode.entry() instanceof OrderEntry.Loop ? 1 : 0;
			}
			else {
				ofReader = ofReader.block();
			}
		}
		if (ofNode.list() != ofReader.list() || ofNode.index() >= ofReader.index()) {
			return Optional.of(ReaderError.NOT_BEFORE);
		}
		return loops == rounds ? Optional.empty() : Optional.of(ReaderError.ROUND_SELECTOR_COUNT);
	}

	/** @param reader the place of the reader; {@code null} when the order does not name it */
	private Optional<ReaderError> errorOfTheLoop(String loop, Place reader) {
		if (!aliases.contains(loop)) {
			return Optional.of(ReaderError.UNKNOWN_NODE);
		}
		return reader == null || !places.containsKey(loop) || reader.isInLoop(loop) ? Optional.empty()
				: Optional.of(ReaderError.OUTSIDE_LOOP);
	}

	/**
	 * Adds the place of each entry in a list, and then of the entries in the lists of that entry. The recursion is as
	 * deep as the blocks of the order.
	 *
	 * @param block the place of the entry that holds the list; {@code null} for the order itself
	 * @param list  the number of the list in that entry
	 */
	private void addPlaces(List<OrderEntry> entries, Place block, int list) {
		int level = block == null ? 0 : block.level() + 1;
		for (int index = 0; index < entries.size(); index++) {
			OrderEntry entry = entries.get(index);
			Place place = new Place(entry, block, list, index, level);
			places.putIfAbsent(entry.alias(), place);
			List<List<OrderEntry>> lists = listsOf(entry);
			for (int i = 0; i < lists.size(); i++) {
				addPlaces(lists.get(i), place, i);
			}
		}
	}

	/** Only 1 of the 2 lists of an IF executes, so they are different lists, the same as 2 branches of a Parallel. */
	private static List<List<OrderEntry>> listsOf(OrderEntry entry) {
		return switch (entry) {
			case OrderEntry.Step _, OrderEntry.Script _ -> List.of();
			case OrderEntry.If condition -> List.of(condition.then(), condition.otherwise());
			case OrderEntry.Loop loop -> List.of(loop.body());
			case OrderEntry.Parallel parallel -> parallel.branches();
		};
	}

	/**
	 * The place of 1 entry in the order.
	 *
	 * @param block the place of the entry that holds this one; {@code null} at the top of the order
	 * @param list  the number of the list in that entry
	 * @param index the index in the list
	 * @param level the number of blocks around the entry
	 */
	private record Place(OrderEntry entry, Place block, int list, int index, int level) {

		boolean isInLoop(String alias) {
			for (Place around = block; around != null; around = around.block) {
				if (around.entry instanceof OrderEntry.Loop loop && loop.alias().equals(alias)) {
					return true;
				}
			}
			return false;
		}

		/** Only the level: the entry gives the alias of the node. */
		@Override
		public String toString() {
			return "Place[level=" + level + "]";
		}

	}

}
