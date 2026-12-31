package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// The fields of `node` have an empty list at the place of the list, and each request gets its part there.
record FilledDividedNode(DivisibleNode node, DividedList list) implements FilledNode {

	@Override
	public String alias() {
		return node.alias();
	}

	@Override
	public String path() {
		return node.path();
	}

	@Override
	public List<Integer> round() {
		return node.round();
	}

	@Override
	public FilledRequest filledRequest() {
		return node.filledRequest();
	}

	@Override
	public @Nullable NodeRetry retry() {
		return node.retry();
	}

}
