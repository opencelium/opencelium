package io.opencelium.execution.data;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.reference.RoundSelector;
import io.opencelium.execution.reference.RoundSelector.EachRound;
import io.opencelium.execution.reference.SourceLists;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

final class ReadPlan {

	private final SourceLists sourceLists;

	private final Map<String, Set<DataKey>> dataOfReader = new HashMap<>();

	/** The references that a reader names with their full values. */
	private final Map<String, Set<DataKey>> wholeValuesOfReader = new HashMap<>();

	/** The references whose values the run keeps for a reader only element by element. */
	private final Map<String, Set<DataKey>> elementValuesOfReader = new HashMap<>();

	private final Map<DataKey, NodeRead> reads = new HashMap<>();

	private final Map<String, Map<DataKey, NodeData>> resultsOfNode = new HashMap<>();

	private final Map<String, Map<DataKey, NodeData>> resultsOfRequests = new HashMap<>();

	private final Map<String, Map<DataKey, ScriptResult>> resultsOfScript = new HashMap<>();

	private final Map<DataKey, StartData> startData = new HashMap<>();

	private final Map<DataKey, GlobalParam> globalVariables = new HashMap<>();

	private final Map<String, Set<DataKey>> readsUntilNode = new HashMap<>();

	private final Map<String, Set<DataKey>> readsUntilLoop = new HashMap<>();

	private final Map<String, Set<DataKey>> readsOfRounds = new HashMap<>();

	ReadPlan(List<OrderEntry> order, Map<String, List<WorkflowReference>> references,
			Map<String, List<WorkflowReference>> elementReferences) {
		this.sourceLists = SourceLists.of(order);
		references.forEach((reader, ofReader) -> ofReader.forEach(reference -> add(reader, reference, false)));
		elementReferences.forEach((reader, ofReader) -> ofReader
			.forEach(reference -> add(reader, reference, isAListInAValue(reader, reference))));
	}

	List<String> loopsAround(String alias) {
		return sourceLists.loopsAround(alias);
	}

	boolean hasASourceList(String reader, WorkflowReference reference) {
		return sourceLists.sourceListOf(reader, reference).isPresent();
	}

	Optional<WorkflowReference> failedOf(String reader, WorkflowReference reference) {
		return sourceLists.failedOf(reader, reference);
	}

	int roundOf(String loop, String reader, List<Integer> rounds) {
		return rounds.get(loopsAround(reader).indexOf(loop));
	}

	boolean names(String reader, WorkflowReference reference) {
		return dataOfReader.getOrDefault(reader, Set.of()).contains(DataKey.of(reference));
	}

	boolean keepsElementByElement(String reader, WorkflowReference reference) {
		return elementValuesOfReader.getOrDefault(reader, Set.of()).contains(DataKey.of(reference));
	}

	NodeRead readOf(DataKey key) {
		return reads.get(key);
	}

	/** The key of the full value when the reader names it, and else of the values element by element. */
	DataKey keptKeyOf(String reader, WorkflowReference reference) {
		DataKey key = keyOf(reader, reference);
		return wholeValuesOfReader.getOrDefault(reader, Set.of()).contains(DataKey.of(reference)) ? key
				: key.elementByElement();
	}

	DataKey elementKeyOf(String reader, WorkflowReference reference) {
		return keyOf(reader, reference).elementByElement();
	}

	private DataKey keyOf(String reader, WorkflowReference reference) {
		DataKey key = DataKey.ofKeptValue(reference);
		return reference instanceof NodeData data && selectsARequest(reader, data) ? key.forARequest() : key;
	}

	/**
	 * A list in a path of 1 value, so that the run needs only its values element by element. A path with the number of
	 * a round gives its list only to the reader, and an item of a LOOP is kept already.
	 */
	private boolean isAListInAValue(String reader, WorkflowReference reference) {
		boolean selectsEachRound = switch (reference) {
			case NodeData data -> data.rounds().contains(new EachRound());
			case ScriptResult result -> result.rounds().contains(new EachRound());
			case RoundElement _, RoundNumber _, StartData _, GlobalParam _ -> false;
		};
		return !selectsEachRound && !(reference instanceof RoundElement) && hasASourceList(reader, reference)
				&& DataKey.pathWithARound(reference).isEmpty();
	}

	Map<DataKey, NodeData> resultsOfNode(String alias) {
		return Collections.unmodifiableMap(resultsOfNode.getOrDefault(alias, Map.of()));
	}

	Map<DataKey, NodeData> resultsOfARequest(String alias) {
		return Collections.unmodifiableMap(resultsOfRequests.getOrDefault(alias, Map.of()));
	}

	Map<DataKey, ScriptResult> resultsOfScript(String alias) {
		return Collections.unmodifiableMap(resultsOfScript.getOrDefault(alias, Map.of()));
	}

	Map<DataKey, StartData> startData() {
		return Collections.unmodifiableMap(startData);
	}

	Map<DataKey, GlobalParam> globalVariables() {
		return Collections.unmodifiableMap(globalVariables);
	}

	List<NodeRead> readsUntilNode(String reader) {
		return readsIn(readsUntilNode, reader);
	}

	List<NodeRead> readsUntilLoop(String loop) {
		return readsIn(readsUntilLoop, loop);
	}

	List<NodeRead> readsOfRounds(String loop) {
		return readsIn(readsOfRounds, loop);
	}

	private List<NodeRead> readsIn(Map<String, Set<DataKey>> keys, String alias) {
		return keys.getOrDefault(alias, Set.of()).stream().map(reads::get).toList();
	}

	private void add(String reader, WorkflowReference reference, boolean elementByElement) {
		add(dataOfReader, reader, DataKey.of(reference));
		add(elementByElement ? elementValuesOfReader : wholeValuesOfReader, reader, DataKey.of(reference));
		DataKey key = elementByElement ? elementKeyOf(reader, reference) : keyOf(reader, reference);
		switch (reference) {
			case NodeData data -> {
				(key.selectsARequest() ? resultsOfRequests : resultsOfNode)
					.computeIfAbsent(data.alias(), _ -> new HashMap<>())
					.put(key, data);
				addReadOfNode(reader, key, data.alias(), data.rounds());
			}
			case ScriptResult result -> {
				resultsOfScript.computeIfAbsent(result.alias(), _ -> new HashMap<>()).put(key, result);
				addReadOfNode(reader, key, result.alias(), result.rounds());
			}
			case StartData data -> {
				startData.put(key, data);
				addRead(reader, new NodeRead(key, List.of(), 0, 1));
			}
			case GlobalParam param -> {
				globalVariables.put(key, param);
				addRead(reader, new NodeRead(key, List.of(), 0, 1));
			}
			case RoundElement _, RoundNumber _ -> {
			}
		}
	}

	/**
	 * A correct reference has 1 round selector for each LOOP around the node that is not around the reader. So 1 more
	 * selects a request. The same text means each request for a reader in the LOOP, and each round for one after it.
	 */
	private boolean selectsARequest(String reader, NodeData data) {
		return data.rounds().size() > sourceLists.loopsBetween(reader, data.alias()).size();
	}

	private void addReadOfNode(String reader, DataKey key, String alias, List<RoundSelector> rounds) {
		List<String> ofNode = loopsAround(alias);
		int commonLoops = ofNode.size() - rounds.size() + (key.selectsARequest() ? 1 : 0);
		ofNode.subList(commonLoops, ofNode.size()).forEach(loop -> add(readsOfRounds, loop, key));
		addRead(reader, new NodeRead(key, rounds, commonLoops, 1));
	}

	/** Each round of a LOOP reads a value from outside again, so the end of the LOOP is the end of such a read. */
	private void addRead(String reader, NodeRead read) {
		List<String> ofReader = loopsAround(reader);
		boolean isAnEnd = ofReader.size() == read.commonLoops() ? add(readsUntilNode, reader, read.key())
				: add(readsUntilLoop, ofReader.get(read.commonLoops()), read.key());
		if (isAnEnd) {
			reads.merge(read.key(), read, (present, _) -> present.withOneMoreEnd());
		}
	}

	private static boolean add(Map<String, Set<DataKey>> keys, String alias, DataKey key) {
		return keys.computeIfAbsent(alias, _ -> new HashSet<>()).add(key);
	}

}
