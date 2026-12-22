package io.opencelium.execution.reference;

import java.util.List;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;

/**
 * The rule for the reader of a reference: it says which nodes and which rounds a node can read, from the order of 1
 * workflow. The reader is the node with the reference.
 */
public final class ReaderRule {

	private ReaderRule() {
	}

	/**
	 * The order can break its own rules, because the check of a workflow names each error of it: it can name an alias 2
	 * times, and then the first entry is the place of the node. It can also not name a node.
	 *
	 * @param aliases the aliases of the nodes of the workflow
	 * @param order   the order of the workflow
	 */
	public static ReaderRule of(Set<String> aliases, List<OrderEntry> order) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Examines a reference, and also each index in its round selectors and in the brackets of its path, which is a
	 * reference to the number of a round. The start data and a Global Param have no rule for the reader.
	 *
	 * @param reader    the alias of the node with the reference
	 * @param reference a reference of that node
	 * @return the reasons why the reader cannot read the data; empty when it can read them. When the order does not name
	 *         the reader or the node, the place gives no reason, because the order has the error.
	 */
	public Set<ReaderError> examine(String reader, WorkflowReference reference) {
		throw new UnsupportedOperationException();
	}

}
