package io.opencelium.execution.authentication;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.request.TooManyRequests;

/// The turns of 1 node at the limits of its connector: each request of the node needs its own. Only the thread of the
/// node may use this object.
public interface RequestTurn {

	/// The first call for a request gets its turn. Only that call and the one after `NOT_NOW` can wait, also for hours, so
	/// hold nothing then that another node waits for. Call it again directly before the request, which counts from the last
	/// call.
	Taken take();

	/// After a `refusal`, no request of the connector goes out until the end of a wait.
	void requestEnded(@Nullable TooManyRequests refusal);

	/// For a request that did not go out. Also permitted without a turn.
	void giveBack();

	enum Taken {

		AT_ONCE,

		/// The values of the authentication steps can be too old now.
		AFTER_A_WAIT,

		/// The node keeps its turn, but the external system refused another request, so this one may not go out yet. The
		/// next call waits.
		NOT_NOW,

		/// No request may go out.
		RUN_ENDS

	}

}
