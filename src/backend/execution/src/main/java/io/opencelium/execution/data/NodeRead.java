package io.opencelium.execution.data;

import java.util.List;

import io.opencelium.execution.reference.RoundSelector;

/** A map must use the {@code key} and not this record, because only the key has an order. */
record NodeRead(DataKey key, List<RoundSelector> rounds, int commonLoops, int ends) {

	NodeRead withOneMoreEnd() {
		return new NodeRead(key, rounds, commonLoops, ends + 1);
	}

}
