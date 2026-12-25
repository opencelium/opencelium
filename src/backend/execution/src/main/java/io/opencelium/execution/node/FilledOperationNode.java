package io.opencelium.execution.node;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestAddress;

/**
 * An {@code operation} node with the values of 1 execution. Its fields still have the placeholders of the items, because
 * each send can have other values. It holds no secret.
 *
 * @param alias         the alias of the node
 * @param path          the JSON Pointer of the node in the workflow
 * @param round         the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for
 *                      a node outside a LOOP
 * @param fields        the fields with the values of this execution, and with the start value of a list
 * @param itemNames     the name of each item that a request of the node names, in the order of the fields. The request
 *                      for a later page of a list can name an item that the first request does not name.
 * @param address       the accepted address of the URL, which each request of this execution must have
 * @param filledRequest the field {@code request} of the node with its values, for the execution data
 * @param connector     the connector of the node
 * @param limits        the limits of the run
 * @param maxPages      the limit of the run for the pages of 1 list
 */
record FilledOperationNode(String alias, String path, List<Integer> round, NodeFields fields, Set<String> itemNames,
		RequestAddress address, FilledRequest filledRequest, NodeConnector connector, PathLimits limits,
		int maxPages) implements FilledNode {

	/** Copies the rounds, and the names in their order, so that the node does not change after its constructor. */
	FilledOperationNode {
		round = List.copyOf(round);
		itemNames = Collections.unmodifiableSet(new LinkedHashSet<>(itemNames));
	}

	/** Without a field of the node: it can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "FilledOperationNode[alias=" + alias + ", path=" + path + ", round=" + round + "]";
	}

}
