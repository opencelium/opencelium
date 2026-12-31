package io.opencelium.execution.reference;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.path.ElementPath;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

/// The source list of a reference is the list at its first `[*]`, filter or slice: in a round or request selector, or
/// in the path. The headers have no list, so a path to them names no element.
public final class SourceLists {

	private static final String ROUNDS = "rounds ";

	private static final String REQUESTS = "requests ";

	/// Not a `Map.copyOf`: a client can choose many aliases with 1 hash code, and a HashMap stays fast.
	private final Map<String, List<String>> loopsAround = new HashMap<>();

	private SourceLists() {
	}

	/// The order can be incorrect, because the check of a workflow names each of its errors.
	public static SourceLists of(List<OrderEntry> order) {
		SourceLists lists = new SourceLists();
		lists.addLoops(order, List.of());
		return lists;
	}

	/// The LOOPs around a node, from the outer one to the inner one.
	public List<String> loopsAround(String alias) {
		List<String> loops = loopsAround.get(alias);
		if (loops == null) {
			throw new IllegalArgumentException("The order of the workflow does not name this node.");
		}
		return loops;
	}

	/// The LOOPs around `alias` that are not around `reader`: a reference has 1 round selector for each of them.
	public List<String> loopsBetween(String reader, String alias) {
		List<String> ofNode = loopsAround.getOrDefault(alias, List.of());
		List<String> ofReader = loopsAround.getOrDefault(reader, List.of());
		int common = 0;
		while (common < ofNode.size() && ofReader.contains(ofNode.get(common))) {
			common++;
		}
		return ofNode.subList(common, ofNode.size());
	}

	/// Empty for a reference without a source list. 2 references have the same source list when the results are equal.
	public Optional<SourceList> sourceListOf(String reader, WorkflowReference reference) {
		return switch (reference) {
			case NodeData data -> ofSelectors(reader, data.alias(), data.rounds()).or(() -> ofTheData(data));
			case ScriptResult result -> ofSelectors(reader, result.alias(), result.rounds()).or(
					() -> ofAPath("script " + result.alias() + textOf(result.rounds()), result.path()));
			case RoundElement element -> ofAPath("item " + element.alias(), element.path());
			case StartData data -> data.part() == StartPart.HEADER ? Optional.empty()
					: ofAPath("webhook " + data.part(), data.path());
			case GlobalParam param -> ofAPath("global " + param.name(), param.path());
			case RoundNumber _ -> Optional.empty();
		};
	}

	/// A description of 1 element needs this, because its 1 source list gives the number of the elements. References
	/// without a source list do not count.
	public boolean nameOneList(String reader, List<WorkflowReference> references) {
		List<SourceList> lists = references.stream()
			.map(reference -> sourceListOf(reader, reference))
			.flatMap(Optional::stream)
			.toList();
		// Not a set: an OpenCelium user can choose many paths with 1 hash code.
		return !lists.isEmpty() && lists.stream().allMatch(lists.getFirst()::equals);
	}

	/// The `failed` reference of the rounds or requests that are the source list of `reference`; empty for another
	/// source list. A round or a request gives no element when its node failed or did not execute.
	public Optional<WorkflowReference> failedOf(String reader, WorkflowReference reference) {
		if (!(reference instanceof NodeData data)) {
			return Optional.empty();
		}
		int each = indexOfEach(data.rounds());
		if (each < 0) {
			return Optional.empty();
		}
		int loops = loopsBetween(reader, data.alias()).size();
		// A request selector stays only when the requests are the source list.
		List<RoundSelector> selectors = each < loops
				? data.rounds().subList(0, Math.min(loops, data.rounds().size()))
				: data.rounds();
		return Optional.of(new NodeData(data.alias(), selectors, NodePart.FAILED, ReferencePath.FULL_VALUE, false));
	}

	private Optional<SourceList> ofSelectors(String reader, String alias, List<RoundSelector> selectors) {
		int each = indexOfEach(selectors);
		if (each < 0) {
			return Optional.empty();
		}
		List<String> loops = loopsBetween(reader, alias);
		String list = each < loops.size() ? ROUNDS + loops.get(each) : REQUESTS + alias;
		return Optional.of(new SourceList(list + textOf(selectors.subList(0, each))));
	}

	private static Optional<SourceList> ofTheData(NodeData data) {
		return switch (data.part()) {
			case REQUEST_HEADER, RESPONSE_HEADER -> Optional.empty();
			case REQUEST_PATH, REQUEST_QUERY, REQUEST_BODY, RESPONSE_STATUS, RESPONSE_BODY, FAILED ->
				ofAPath(data.alias() + textOf(data.rounds()) + ' ' + data.part(), data.path());
		};
	}

	private static Optional<SourceList> ofAPath(String value, ReferencePath path) {
		return ElementPath.of(path.text()).map(parts -> new SourceList(value + ' ' + parts.list()));
	}

	private static int indexOfEach(List<RoundSelector> selectors) {
		return IntStream.range(0, selectors.size())
			.filter(i -> selectors.get(i) instanceof EachRound)
			.findFirst()
			.orElse(-1);
	}

	private static String textOf(List<RoundSelector> selectors) {
		return selectors.stream().map(RoundSelector::text).collect(Collectors.joining());
	}

	private void addLoops(List<OrderEntry> entries, List<String> loops) {
		for (OrderEntry entry : entries) {
			loopsAround.putIfAbsent(entry.alias(), loops);
			switch (entry) {
				case OrderEntry.Step _, OrderEntry.Script _ -> {
				}
				case OrderEntry.If condition -> {
					addLoops(condition.then(), loops);
					addLoops(condition.otherwise(), loops);
				}
				case OrderEntry.Loop loop -> {
					List<String> withLoop = new ArrayList<>(loops);
					withLoop.add(loop.alias());
					addLoops(loop.body(), List.copyOf(withLoop));
				}
				case OrderEntry.Parallel parallel -> parallel.branches().forEach(branch -> addLoops(branch, loops));
			}
		}
	}

}
