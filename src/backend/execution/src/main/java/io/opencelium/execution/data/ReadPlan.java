package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.reference.RoundSelector;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.reference.WorkflowReference.NodeData;
import io.opencelium.execution.reference.WorkflowReference.RoundElement;
import io.opencelium.execution.reference.WorkflowReference.RoundNumber;
import io.opencelium.execution.reference.WorkflowReference.ScriptResult;
import io.opencelium.execution.reference.WorkflowReference.StartData;

final class ReadPlan {

	private final Map<String, List<String>> loopsAround = new HashMap<>();

	private final Map<String, Set<DataKey>> dataOfReader = new HashMap<>();

	private final Map<DataKey, NodeRead> reads = new HashMap<>();

	private final Map<String, Map<DataKey, NodeData>> resultsOfNode = new HashMap<>();

	private final Map<String, Map<DataKey, NodeData>> resultsOfRequests = new HashMap<>();

	private final Map<String, Map<DataKey, ScriptResult>> resultsOfScript = new HashMap<>();

	private final Map<DataKey, StartData> startData = new HashMap<>();

	private final Map<DataKey, GlobalParam> globalVariables = new HashMap<>();

	private final Map<String, Set<DataKey>> readsUntilNode = new HashMap<>();

	private final Map<String, Set<DataKey>> readsUntilLoop = new HashMap<>();

	private final Map<String, Set<DataKey>> readsOfRounds = new HashMap<>();

	ReadPlan(List<OrderEntry> order, Map<String, List<WorkflowReference>> references) {
		addLoops(order, List.of());
		references.forEach((reader, ofReader) -> ofReader.forEach(reference -> add(reader, reference)));
	}

	List<String> loopsAround(String alias) {
		List<String> loops = loopsAround.get(alias);
		if (loops == null) {
			throw new IllegalArgumentException("The order of the workflow does not name this node.");
		}
		return loops;
	}

	int roundOf(String loop, String reader, List<Integer> rounds) {
		return rounds.get(loopsAround(reader).indexOf(loop));
	}

	boolean names(String reader, WorkflowReference reference) {
		return dataOfReader.getOrDefault(reader, Set.of()).contains(DataKey.of(reference));
	}

	NodeRead readOf(DataKey key) {
		return reads.get(key);
	}

	DataKey keptKeyOf(String reader, WorkflowReference reference) {
		DataKey key = DataKey.ofKeptValue(reference);
		return reference instanceof NodeData data && selectsARequest(reader, data) ? key.forARequest() : key;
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

	Collection<StartData> startData() {
		return Collections.unmodifiableCollection(startData.values());
	}

	Collection<GlobalParam> globalVariables() {
		return Collections.unmodifiableCollection(globalVariables.values());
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

	private void addLoops(List<OrderEntry> entries, List<String> loops) {
		for (OrderEntry entry : entries) {
			loopsAround.put(entry.alias(), loops);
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

	private void add(String reader, WorkflowReference reference) {
		add(dataOfReader, reader, DataKey.of(reference));
		DataKey key = keptKeyOf(reader, reference);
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
		List<String> ofNode = loopsAround(data.alias());
		long common = ofNode.stream().filter(loopsAround(reader)::contains).count();
		return data.rounds().size() > ofNode.size() - common;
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
