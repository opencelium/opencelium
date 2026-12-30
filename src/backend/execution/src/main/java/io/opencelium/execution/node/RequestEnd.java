package io.opencelium.execution.node;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.request.RetryAfter;

sealed interface RequestEnd {

	record Ended(NodeResult result, @Nullable RetryAfter retryAfter) implements RequestEnd {

		Ended(NodeResult result) {
			this(result, null);
		}

	}

	record NextPage(ReceivedResponse page) implements RequestEnd {

	}

}
