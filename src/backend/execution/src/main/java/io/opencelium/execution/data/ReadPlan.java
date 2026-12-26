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

	/**
	 * @param order      the order of the workflow
	 * @param references the references of each node, by the alias of the node; a node can have 1 reference 2 times. Each
	 *                   reference follows the rule for the reader, which the check of the workflow examined.
	 * @throws IllegalArgumentException when the order does not name a node of the references
	 */
	ReadPlan(List<OrderEntry> order, Map<String, List<WorkflowReference>> references) {
		addLoops(order, List.of());
		references.forEach((reader, ofReader) -> ofReader.forEach(reference -> add(reader, reference)));
	}

	/**
	 * @param alias the alias of a node
	 * @return the alias of each LOOP around the node, from the outer LOOP to the inner LOOP
	 * @throws IllegalArgumentException when the order does not name the node
	 */
	List<String> loopsAround(String alias) {
		List<String> loops = loopsAround.get(alias);
		if (loops == null) {
			throw new IllegalArgumentException("The order of the workflow does not name this node.");
		}
		return loops;
	}

	/**
	 * @param loop   the alias of a LOOP around the reader
	 * @param reader the alias of a node
	 * @param rounds the current rounds of the node
	 * @return the number of the current round of the LOOP
	 */
	int roundOf(String loop, String reader, List<Integer> rounds) {
		return rounds.get(loopsAround(reader).indexOf(loop));
	}

	/** @return {@code true} when the start of the run named the reference for the node */
	boolean names(String reader, WorkflowReference reference) {
		return dataOfReader.getOrDefault(reader, Set.of()).contains(DataKey.of(reference));
	}

	/**
	 * @param key the key of the kept value for a reference that the start of the run named; the reference is to the result
	 *            of a node, to the start data or to a global variable
	 * @return the read of the value
	 */
	NodeRead readOf(DataKey key) {
		return reads.get(key);
	}

	/** @return 1 reference for each value that the run keeps of the request and of the response of the node */
	Collection<NodeData> resultsOfNode(String alias) {
		return Collections.unmodifiableCollection(resultsOfNode.getOrDefault(alias, Map.of()).values());
	}

	/** @return 1 reference for each value that the run keeps of the result of the script node */
	Collection<ScriptResult> resultsOfScript(String alias) {
		return Collections.unmodifiableCollection(resultsOfScript.getOrDefault(alias, Map.of()).values());
	}

	/** @return 1 reference for each value that the run keeps of the start data */
	Collection<StartData> startData() {
		return Collections.unmodifiableCollection(startData.values());
	}

	/** @return 1 reference for each value that the run keeps of a global variable */
	Collection<GlobalParam> globalVariables() {
		return Collections.unmodifiableCollection(globalVariables.values());
	}

	/** @return the reads of the node that end with the node in its round */
	List<NodeRead> readsUntilNode(String reader) {
		return readsIn(readsUntilNode, reader);
	}

	/** @return the reads of the nodes in the LOOP that end with the LOOP: the values are from outside the LOOP */
	List<NodeRead> readsUntilLoop(String loop) {
		return readsIn(readsUntilLoop, loop);
	}

	/** @return the reads that select a round of the LOOP */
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

	/**
	 * @param alias  the alias of the node with the value
	 * @param rounds the round selectors of the reference, 1 for each LOOP around the node that is not around the reader
	 */
	private void addReadOfNode(String reader, DataKey key, String alias, List<RoundSelector> rounds) {
		List<String> ofNode = loopsAround(alias);
		int commonLoops = ofNode.size() - rounds.size();
		ofNode.subList(commonLoops, ofNode.size()).forEach(loop -> add(readsOfRounds, loop, key));
		addRead(reader, new NodeRead(key, rounds, commonLoops, 1));
	}

	/** @param read the read with 1 end, which is the end of this reader or of a LOOP around it */
	private void addRead(String reader, NodeRead read) {
		List<String> ofReader = loopsAround(reader);
		boolean isAnEnd = ofReader.size() == read.commonLoops() ? add(readsUntilNode, reader, read.key())
				: add(readsUntilLoop, ofReader.get(read.commonLoops()), read.key());
		if (isAnEnd) {
			reads.merge(read.key(), read, (present, _) -> present.withOneMoreEnd());
		}
	}

	/** @return {@code false} when the node or the LOOP has the key already */
	private static boolean add(Map<String, Set<DataKey>> keys, String alias, DataKey key) {
		return keys.computeIfAbsent(alias, _ -> new HashSet<>()).add(key);
	}

}
