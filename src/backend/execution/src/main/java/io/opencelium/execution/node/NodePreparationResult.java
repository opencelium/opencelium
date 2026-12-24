package io.opencelium.execution.node;

/** The result of the preparation of 1 node: the node for each of its executions, or its errors. */
public sealed interface NodePreparationResult permits PreparedNode, IncorrectNode {

}
