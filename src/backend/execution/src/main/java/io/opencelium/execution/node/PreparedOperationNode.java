package io.opencelium.execution.node;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.RequestAddress;

/**
 * An {@code operation} node after its preparation. Its fields still have the placeholders of the items, because each send
 * can have other values. It holds no secret.
 *
 * @param alias     the alias of the node
 * @param path      the JSON Pointer of the node in the workflow
 * @param fields    the fields of the node
 * @param itemNames the name of each item that a request of the node names, in the order of the fields. The request for a
 *                  later page of a list can name an item that the first request does not name.
 * @param address   the accepted address of the URL, which each request of the node must have
 * @param connector the connector of the node
 * @param limits    the limits of the run
 * @param maxPages  the limit of the run for the pages of 1 list
 */
record PreparedOperationNode(String alias, String path, FixedFields fields, Set<String> itemNames,
		RequestAddress address, NodeConnector connector, PathLimits limits, int maxPages) implements PreparedNode {

	/** Copies the names in their order, so that the node does not change after its constructor. */
	PreparedOperationNode {
		itemNames = Collections.unmodifiableSet(new LinkedHashSet<>(itemNames));
	}

	@Override
	public List<WorkflowReference> references() {
		throw new UnsupportedOperationException("The references of a prepared node have no implementation yet.");
	}

	/** Only the alias and the path: a field of the node can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "PreparedOperationNode[alias=" + alias + ", path=" + path + "]";
	}

}
