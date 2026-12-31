package io.opencelium.execution.node;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.request.RetryAfter;

sealed interface RequestEnd {

	/// A `refused` request permits a next try with each status code.
	record Ended(NodeResult result, @Nullable RetryAfter retryAfter, boolean refused) implements RequestEnd {

		Ended(NodeResult result) {
			this(result, null, false);
		}

	}

	record NextPage(ReceivedResponse page) implements RequestEnd {

	}

}
