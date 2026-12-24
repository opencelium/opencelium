package io.opencelium.execution.data;

import io.opencelium.execution.reference.WorkflowReference.NodeData;

/**
 * 1 part of the result of a node, with all nodes that read it. A reference has 1 round selector for each LOOP that is
 * around the node with the result and not around the reader. So the other LOOPs around the node, the common LOOPs, are
 * the same for each reader, and they are around the reader too.
 *
 * @param key         the key of the reference. A map uses it and not this record, because only the key has an order.
 * @param reference   the reference of the readers
 * @param commonLoops the number of LOOPs around the node and around each reader
 * @param ends        the number of nodes and LOOPs that must end until no node can read the result again
 */
record NodeRead(DataKey key, NodeData reference, int commonLoops, int ends) {

}
