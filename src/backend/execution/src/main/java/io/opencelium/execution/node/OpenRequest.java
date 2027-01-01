package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.request.PreparedRequest;

/// The open request of 1 execution of a node. Only the thread of the node may use it.
final class OpenRequest {

	/// The 1 method whose lost request the next process sends again.
	private static final String SAFE_METHOD = "GET";

	private final @Nullable OpenRequests saved;

	private final String alias;

	private final List<Integer> round;

	private boolean marked;

	private boolean anEarlierOneWentOut;

	/// `saved` is `null` outside a run.
	OpenRequest(@Nullable OpenRequests saved, String alias, List<Integer> round) {
		this.saved = saved;
		this.alias = alias;
		this.round = round;
	}

	void goesOut(PreparedRequest request) {
		if (saved != null && !SAFE_METHOD.equals(request.method())) {
			saved.goesOut(alias, round);
			marked = true;
		}
	}

	/// After a page of a list or a request of a divided list: the node must not go out again from its start.
	void keepTheMark() {
		anEarlierOneWentOut |= marked;
	}

	/// The request has its failure: until the next send, none is open, when no earlier request went out.
	void hasItsFailure() {
		if (saved != null && marked && !anEarlierOneWentOut) {
			saved.failed(alias, round);
			marked = false;
		}
	}

	RunWait beforeEachRepeat(RunWait wait) {
		return length -> {
			hasItsFailure();
			return wait.beforeTheNextTry(length);
		};
	}

}
