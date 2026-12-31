package io.opencelium.execution.authentication;

/// The turns of 1 node at the limits of its connector: each request of the node needs its own. Only the thread of the
/// node may use this object.
public interface RequestTurn {

	/// Call it directly before each request, because the request counts from the last call. A node that already has a turn
	/// without a request gets no second one. Without a turn, the call can wait for hours, so hold nothing that another
	/// node waits for.
	Taken take();

	void requestEnded();

	/// Also permitted without a turn.
	void giveBack();

	enum Taken {

		AT_ONCE,

		/// The values of the authentication steps can be too old now.
		AFTER_A_WAIT,

		/// No request may go out.
		RUN_ENDS

	}

}
