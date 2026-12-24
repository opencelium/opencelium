package io.opencelium.execution.data;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.reference.WorkflowReference.NodeData;

/**
 * Holds what the nodes of 1 run read from the results of other nodes, each value until no node can read it again. It
 * knows the references of each node from the start of the run, so it counts the nodes that can still read a value, and the
 * end of the reads of the last one deletes the value.
 * <p>
 * The nodes of parallel branches use it at the same time on different threads. Each operation is short and holds the 1
 * lock of the object, so an operation never sees a part of another one. The evaluation of a path is long, and it is the
 * work of the caller between 2 operations. The last reader of a value can end in that time, so {@link #keep} examines
 * the readers again.
 */
final class KeptValues {

	/** What each node with open reads can read, by the alias of the node. */
	private final Map<String, Map<DataKey, WorkflowReference>> openReads = new HashMap<>();

	/** The alias of each node whose reads have ended. */
	private final Set<String> endedReaders = new HashSet<>();

	/** The data of each node that a node with open reads reads, by the alias of the node with the data. */
	private final Map<String, Map<DataKey, ReadData>> readData = new HashMap<>();

	/** The alias of each node that has a response. */
	private final Set<String> nodesWithResponse = new HashSet<>();

	/** @param references the references of each node, by the alias of the node; a node can have 1 reference 2 times */
	KeptValues(Map<String, List<WorkflowReference>> references) {
		references.forEach((reader, ofReader) -> {
			Map<DataKey, WorkflowReference> reads = new HashMap<>();
			ofReader.forEach(reference -> reads.put(DataKey.of(reference), reference));
			openReads.put(reader, reads);
			reads.forEach((key, reference) -> {
				if (reference instanceof NodeData data) {
					readData.computeIfAbsent(data.alias(), _ -> new HashMap<>())
						.computeIfAbsent(key, _ -> new ReadData(data)).readers++;
				}
			});
		});
	}

	/**
	 * Ends the reads of a node, and deletes each value that no other node can read.
	 *
	 * @param reader the alias of the node
	 * @throws IllegalStateException when the reads of the node have ended
	 */
	synchronized void endReads(String reader) {
		if (!endedReaders.add(Objects.requireNonNull(reader, "alias"))) {
			throw new IllegalStateException("A node ends 1 time, and the engine wrote a second end.");
		}
		Map<DataKey, WorkflowReference> reads = openReads.remove(reader);
		if (reads == null) {
			return;
		}
		reads.forEach((key, reference) -> {
			if (reference instanceof NodeData data) {
				readData.get(data.alias()).computeIfPresent(key, (_, read) -> --read.readers == 0 ? null : read);
			}
		});
	}

	/**
	 * @param alias the alias of a node that ends
	 * @return the references to the data of this node that a node can still read, 1 for each key
	 */
	synchronized Map<DataKey, NodeData> readsOf(String alias) {
		Map<DataKey, NodeData> reads = new HashMap<>();
		readData.getOrDefault(alias, Map.of()).forEach((key, read) -> reads.put(key, read.reference));
		return reads;
	}

	/**
	 * Keeps the values of a node that got a response, but no value whose last reader ended after {@link #readsOf}.
	 *
	 * @param alias  the alias of the node
	 * @param values the results of the paths of the references
	 */
	synchronized void keep(String alias, Map<DataKey, PathValue> values) {
		nodesWithResponse.add(alias);
		Map<DataKey, ReadData> ofNode = readData.getOrDefault(alias, Map.of());
		values.forEach((key, value) -> {
			ReadData read = ofNode.get(key);
			if (read != null) {
				read.value = value;
			}
		});
	}

	/**
	 * @param reader    the alias of the node with the reference
	 * @param reference the reference
	 * @return the kept result of the reference; empty when the reference reads no data that a node has
	 * @throws IllegalStateException when the reads of the node have ended, or when the start of the run did not name the
	 *                               reference for the node
	 */
	synchronized Optional<PathValue> read(String reader, WorkflowReference reference) {
		checkOpen(reader);
		DataKey key = DataKey.of(reference);
		if (!openReads.getOrDefault(reader, Map.of()).containsKey(key)) {
			throw new IllegalStateException("The start of the run did not name this reference for the node.");
		}
		return reference instanceof NodeData data ? Optional.ofNullable(readData.get(data.alias()).get(key).value)
				: Optional.empty();
	}

	/**
	 * @param reader the alias of a node that asks for a value
	 * @throws IllegalStateException when the reads of the node have ended
	 */
	synchronized void checkOpen(String reader) {
		if (endedReaders.contains(reader)) {
			throw new IllegalStateException("The reads of this node have ended.");
		}
	}

	/** @return {@code true} when the node ended with a response */
	synchronized boolean hasResponse(String alias) {
		return nodesWithResponse.contains(alias);
	}

	/** @return a copy with each JSON text in this object, also a text that no node can read; a text can be a credential */
	synchronized Set<String> texts() {
		Set<String> texts = new HashSet<>();
		readData.values().forEach(ofNode -> ofNode.values().forEach(read -> {
			if (read.value instanceof JsonText(String text)) {
				texts.add(text);
			}
		}));
		return texts;
	}

	/** 1 part of the result of a node that at least 1 node with open reads reads. */
	private static final class ReadData {

		private final NodeData reference;

		/** The number of nodes with open reads that have the reference. */
		private int readers;

		/** The result of the path; {@code null} before the end of the node, and when the node does not have the data. */
		private PathValue value;

		ReadData(NodeData reference) {
			this.reference = reference;
		}

	}

}
