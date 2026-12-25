package io.opencelium.execution.node;

import io.opencelium.execution.path.ReceivedResponse;

/** What 1 request of an {@code operation} node gives to the execution of the node. */
sealed interface RequestEnd {

	/** The execution has its result: the node has no next page, or the request failed or did not go out. */
	record Ended(NodeResult result) implements RequestEnd {

	}

	/**
	 * The request gave 1 page of a list, and the list has a next page.
	 *
	 * @param page the response with this page
	 */
	record NextPage(ReceivedResponse page) implements RequestEnd {

	}

}
