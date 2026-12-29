package io.opencelium.execution.node;

import io.opencelium.execution.path.ReceivedResponse;

sealed interface RequestEnd {

	record Ended(NodeResult result) implements RequestEnd {

	}

	record NextPage(ReceivedResponse page) implements RequestEnd {

	}

}
