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

	private final @Nullable FilledRequest filled;

	private boolean marked;

	private boolean anEarlierOneWentOut;

	/// `saved` is `null` outside a run, and `filled` is `null` for a node with a divided list.
	OpenRequest(@Nullable OpenRequests saved, String alias, List<Integer> round, @Nullable FilledRequest filled) {
		this.saved = saved;
		this.alias = alias;
		this.round = round;
		this.filled = filled;
	}

	/// `false` when the request must not go out, because no later process would know that it went out.
	boolean goesOut(PreparedRequest request) {
		if (saved != null && !SAFE_METHOD.equals(request.method())) {
			if (!saved.goesOut(alias, round, anEarlierOneWentOut ? null : filled)) {
				return false;
			}
			marked = true;
		}
		return true;
	}

	/// After a page of a list: the list must not go out again from its start.
	void keepTheMark() {
		anEarlierOneWentOut |= marked;
	}

	/// The request has its failure: until the next send, none is open, when no earlier page of a list went out.
	void hasItsFailure() {
		if (saved != null && marked && !anEarlierOneWentOut) {
			saved.failed(alias, round);
			marked = false;
		}
	}

	/// Before the wait for a next try. 1 write with the failure, so that a try never gets lost in the count.
	void beforeARepeat(NodeProgress.Tries tries) {
		if (saved != null) {
			saved.tried(alias, round, tries, !anEarlierOneWentOut);
			marked = marked && anEarlierOneWentOut;
		}
	}

	/// The next page has its own tries.
	void beforeTheNextPage(int repeats) {
		if (saved != null) {
			saved.tried(alias, round, new NodeProgress.Tries(0, repeats, null, null, null), false);
		}
	}

	void requestOfAListEnded(int number, NodeProgress.Requests requests, int repeats) {
		if (saved != null) {
			saved.requestEnded(alias, round, number, requests, repeats);
			marked = false;
		}
	}

}
