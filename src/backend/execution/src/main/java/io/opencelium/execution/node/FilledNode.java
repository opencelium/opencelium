package io.opencelium.execution.node;

import java.util.List;

/**
 * A node with the values of the run for 1 of its executions. Its placeholders and its headers with a secret global
 * variable have no value yet, because the send gives them their values. So no plaintext of a secret waits with the node.
 */
public sealed interface FilledNode extends NodeFillResult
		permits FilledRequestNode, SecretRequestNode, FilledOperationNode {

	/** @return the alias of the node */
	String alias();

	/** @return the JSON Pointer of the node in the workflow */
	String path();

	/**
	 * @return the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a node
	 *         outside a LOOP
	 */
	List<Integer> round();

}
