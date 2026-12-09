package io.opencelium.core.invoker;

import io.opencelium.common.invoker.Invoker;

/**
 * The rules of the pagination of an operation: the attributes that its paging kind needs and permits, the 1 target,
 * and the place of the target in the request with its start value.
 */
final class PaginationRules implements RuleSet {

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
