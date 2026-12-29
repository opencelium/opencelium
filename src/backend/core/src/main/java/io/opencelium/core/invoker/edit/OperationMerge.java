package io.opencelium.core.invoker.edit;

import io.opencelium.core.invoker.model.JsonObjectBody;

sealed interface OperationMerge {

	/** A {@link JsonObjectBody} and no map: its text hides the values. */
	record Merged(JsonObjectBody jsonForm) implements OperationMerge {

	}

	record OtherId() implements OperationMerge {

	}

	record UnknownId() implements OperationMerge {

	}

}
