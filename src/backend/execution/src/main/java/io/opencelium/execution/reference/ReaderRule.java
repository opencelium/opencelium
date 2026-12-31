package io.opencelium.execution.reference;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntPredicate;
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

public final class ReaderRule {

	/** Not {@link Set#copyOf}: a client can choose many aliases with 1 hash code, and a {@link HashSet} stays fast. */
	private final Set<String> aliases;

	private final Set<String> divided;

	private final Map<String, Place> places = new HashMap<>();

	private ReaderRule(Set<String> aliases, Set<String> divided) {
		this.aliases = new HashSet<>(aliases);
		this.divided = new HashSet<>(divided);
	}

	/**
	 * The order can be incorrect, because the check of a workflow names each of its errors: it can name an alias 2
	 * times, or not name a node, which then gives no error of its place here. A node in {@code divided} has no 1
	 * request and no 1 response, so only {@code failed} can have no request selector.
	 */
	public static ReaderRule of(Set<String> aliases, List<OrderEntry> order, Set<String> divided) {
		ReaderRule rule = new ReaderRule(aliases, divided);
		rule.addPlaces(order, null, 0);
		return rule;
	}

	public Set<ReaderError> examine(String reader, WorkflowReference reference) {
		Set<ReaderError> errors = EnumSet.noneOf(ReaderError.class);
		Place place = places.get(reader);
		Optional<ReaderError> ofTheNode = switch (reference) {
			case NodeData data -> errorOfTheNode(data.alias(), OrderEntry.Step.class, ReaderError.NO_REQUEST, place,
					loops -> hasItsSelectors(data, loops));
			case ScriptResult result -> errorOfTheNode(result.alias(), OrderEntry.Script.class, ReaderError.NO_RESULT,
					place, loops -> result.rounds().size() == loops);
			case RoundElement _, RoundNumber _, StartData _, GlobalParam _ -> Optional.empty();
		};
		ofTheNode.ifPresent(errors::add);
		loopsOf(reference).forEach(loop -> errorOfTheLoop(loop, place).ifPresent(errors::add));
		return errors;
	}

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

	/** The request selector of a node with a divided list comes after the round selectors of the LOOPs. */
	private boolean hasItsSelectors(NodeData data, int loops) {
		int selectors = data.rounds().size();
		if (!divided.contains(data.alias())) {
			return selectors == loops;
		}
		return selectors == loops + 1 || selectors == loops && data.part() == NodePart.FAILED;
	}

	private Optional<ReaderError> errorOfTheNode(String alias, Class<? extends OrderEntry> kind,
			ReaderError ofAnotherKind, Place reader, IntPredicate isCorrectForTheLoops) {
		if (!aliases.contains(alias)) {
			return Optional.of(ReaderError.UNKNOWN_NODE);
		}
		Place node = places.get(alias);
		if (node != null && !kind.isInstance(node.entry())) {
			return Optional.of(ofAnotherKind);
		}
		if (node == null || reader == null) {
			return Optional.empty();
		}
		return errorOfThePlace(node, reader, isCorrectForTheLoops);
	}

	private static Optional<ReaderError> errorOfThePlace(Place node, Place reader, IntPredicate isCorrectForTheLoops) {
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
		return isCorrectForTheLoops.test(loops) ? Optional.empty() : Optional.of(ReaderError.ROUND_SELECTOR_COUNT);
	}

	private Optional<ReaderError> errorOfTheLoop(String loop, Place reader) {
		if (!aliases.contains(loop)) {
			return Optional.of(ReaderError.UNKNOWN_NODE);
		}
		return reader == null || !places.containsKey(loop) || reader.isInLoop(loop) ? Optional.empty()
				: Optional.of(ReaderError.OUTSIDE_LOOP);
	}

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

	private static List<List<OrderEntry>> listsOf(OrderEntry entry) {
		return switch (entry) {
			case OrderEntry.Step _, OrderEntry.Script _ -> List.of();
			case OrderEntry.If condition -> List.of(condition.then(), condition.otherwise());
			case OrderEntry.Loop loop -> List.of(loop.body());
			case OrderEntry.Parallel parallel -> parallel.branches();
		};
	}

	private record Place(OrderEntry entry, Place block, int list, int index, int level) {

		boolean isInLoop(String alias) {
			for (Place around = block; around != null; around = around.block) {
				if (around.entry instanceof OrderEntry.Loop loop && loop.alias().equals(alias)) {
					return true;
				}
			}
			return false;
		}

		/** Without the entry, which has the aliases: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Place[level=" + level + "]";
		}

	}

}
