package io.opencelium.execution.data;

import java.util.List;

import io.opencelium.execution.reference.RoundSelector;

/**
 * 1 part of the result of a node, or 1 value of the start data or of a global variable, with all nodes that read it. A
 * reference has 1 round selector for each LOOP that is around the node with the result and not around the reader. So the
 * other LOOPs around the node, the common LOOPs, are the same for each reader, and they are around the reader too. The
 * data of the start is outside each LOOP, so it has no round selector and no common LOOP.
 *
 * @param key         the key of the kept value. A map uses it and not this record, because only the key has an order.
 * @param rounds      the round selectors of the readers, from the outer LOOP to the inner LOOP
 * @param commonLoops the number of LOOPs around the node and around each reader
 * @param ends        the number of nodes and LOOPs that must end until no node can read the result again
 */
record NodeRead(DataKey key, List<RoundSelector> rounds, int commonLoops, int ends) {

	/** @return the read with 1 more node or LOOP that must end */
	NodeRead withOneMoreEnd() {
		return new NodeRead(key, rounds, commonLoops, ends + 1);
	}

}
