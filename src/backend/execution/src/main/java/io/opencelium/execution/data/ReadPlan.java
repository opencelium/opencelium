package io.opencelium.execution.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.NodeData;

/**
 * Says for 1 run which node reads which data, and which end is the last one of these reads. The order and the references
 * of the workflow give it at the start of the run, and it does not change after that.
 * <p>
 * The reads of a node end with the node in its round. But each round of a LOOP reads a value from outside the LOOP again.
 * So for such a value, the reads of all nodes in the LOOP end with the outermost LOOP that is around the reader and not
 * around the node with the value.
 */
final class ReadPlan {

	/** The LOOPs around each node, from the outer LOOP to the inner LOOP. */
	private final Map<String, List<String>> loopsAround = new HashMap<>();

	/** The data that each node can ask for. */
	private final Map<String, Set<DataKey>> dataOfReader = new HashMap<>();

	private final Map<DataKey, NodeRead> reads = new HashMap<>();

	private final Map<String, Set<DataKey>> readsOfNode = new HashMap<>();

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

	/** @return the read of a reference to the result of a node, which the start of the run named */
	NodeRead readOf(DataKey key) {
		return reads.get(key);
	}

	/** @return the reads of the result of the node */
	List<NodeRead> readsOfNode(String alias) {
		return readsIn(readsOfNode, alias);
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
				case OrderEntry.Step _ -> {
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
		DataKey key = DataKey.of(reference);
		add(dataOfReader, reader, key);
		if (reference instanceof NodeData data) {
			List<String> ofNode = loopsAround(data.alias());
			List<String> ofReader = loopsAround(reader);
			int commonLoops = ofNode.size() - data.rounds().size();
			boolean isAnEnd = ofReader.size() == commonLoops ? add(readsUntilNode, reader, key)
					: add(readsUntilLoop, ofReader.get(commonLoops), key);
			add(readsOfNode, data.alias(), key);
			ofNode.subList(commonLoops, ofNode.size()).forEach(loop -> add(readsOfRounds, loop, key));
			if (isAnEnd) {
				reads.merge(key, new NodeRead(key, data, commonLoops, 1),
						(read, end) -> new NodeRead(key, data, commonLoops, read.ends() + end.ends()));
			}
		}
	}

	/** @return {@code false} when the node or the LOOP has the key already */
	private static boolean add(Map<String, Set<DataKey>> keys, String alias, DataKey key) {
		return keys.computeIfAbsent(alias, _ -> new HashSet<>()).add(key);
	}

}
