package io.opencelium.execution.authentication;

/// The turns of 1 node at the limits of its connector: each request of the node needs its own. Only the thread of the
/// node may use this object.
public interface RequestTurn {

	/// The first call for a request gets its turn. Only that call can wait, also for hours, so hold nothing then that
	/// another node waits for. Call it again directly before the request, which counts from the last call.
	Taken take();

	void requestEnded();

	/// For a request that did not go out. Also permitted without a turn.
	void giveBack();

	enum Taken {

		AT_ONCE,

		/// The values of the authentication steps can be too old now.
		AFTER_A_WAIT,

		/// No request may go out.
		RUN_ENDS

	}

}
