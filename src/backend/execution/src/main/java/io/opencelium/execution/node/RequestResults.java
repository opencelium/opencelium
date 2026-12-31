package io.opencelium.execution.node;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.ReceivedResponse;

public interface RequestResults {

	/// The first request is 0. `response` is `null` when no later node can read one, for example after a timeout.
	/// `request` has no part for an element that is too large, because no request went out.
	void requestEnded(int number, FilledRequest request, @Nullable ReceivedResponse response, boolean failed);

}
