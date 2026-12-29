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

/**
 * Says for 1 run which node reads which data, and which end is the last one of these reads. The order and the references
 * of the workflow give it at the start of the run, and it does not change after that.
 * <p>
 * The reads of a node end with the node in its round. But each round of a LOOP reads a value from outside the LOOP again.
 * So for such a value, the reads of all nodes in the LOOP end with the outermost LOOP that is around the reader and not
 * around the node with the value. The start data and the global variables are outside each LOOP.
 */
final class ReadPlan {

	/** The LOOPs around each node, from the outer LOOP to the inner LOOP. */
	private final Map<String, List<String>> loopsAround = new HashMap<>();

	/** The data that each node can ask for, with the full path of each reference. */
	private final Map<String, Set<DataKey>> dataOfReader = new HashMap<>();

	/** The reads by the key of the value that the run keeps, as in each of the next maps. */
	private final Map<DataKey, NodeRead> reads = new HashMap<>();

	/** 1 reference for each kept value of the request and of the response of a node, by the alias of the node. */
	private final Map<String, Map<DataKey, NodeData>> resultsOfNode = new HashMap<>();

	/** 1 reference for each kept value of the result of a script node, by the alias of the node. */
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

	Collection<NodeData> resultsOfNode(String alias) {
		return Collections.unmodifiableCollection(resultsOfNode.getOrDefault(alias, Map.of()).values());
	}

	Collection<ScriptResult> resultsOfScript(String alias) {
		return Collections.unmodifiableCollection(resultsOfScript.getOrDefault(alias, Map.of()).values());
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

	/** The recursion is as deep as the blocks of the order. */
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
		DataKey key = DataKey.ofKeptValue(reference);
		switch (reference) {
			case NodeData data -> {
				resultsOfNode.computeIfAbsent(data.alias(), _ -> new HashMap<>()).put(key, data);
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
				// The end of the round is the end of these reads.
			}
		}
	}

	private void addReadOfNode(String reader, DataKey key, String alias, List<RoundSelector> rounds) {
		List<String> ofNode = loopsAround(alias);
		int commonLoops = ofNode.size() - rounds.size();
		ofNode.subList(commonLoops, ofNode.size()).forEach(loop -> add(readsOfRounds, loop, key));
		addRead(reader, new NodeRead(key, rounds, commonLoops, 1));
	}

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
