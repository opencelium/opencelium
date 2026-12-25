package io.opencelium.execution.node;

/** The result of the fill of 1 node: the node with the values of 1 execution, or its errors. */
public sealed interface NodeFillResult permits FilledNode, IncorrectNode {

}
