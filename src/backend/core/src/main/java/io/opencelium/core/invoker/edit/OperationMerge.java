package io.opencelium.core.invoker.edit;

import io.opencelium.core.invoker.model.JsonObjectBody;

/**
 * The result of the merge of the JSON form of 1 operation into the JSON form of an invoker. Only a change of the full
 * invoker or an upload adds an operation, removes an operation or changes its ID, so the merge of 1 operation has a
 * result for each of these cases.
 */
sealed interface OperationMerge {

	/**
	 * The body stands at the place of the operation with the operation ID of the path. The JSON form is a JSON object
	 * body, the same input of the check as the body of a change of the full invoker, and its text hides each value,
	 * because the JSON form holds each value of the invoker, which can be a credential.
	 *
	 * @param jsonForm the JSON object of the invoker with the body as the operation
	 */
	record Merged(JsonObjectBody jsonForm) implements OperationMerge {

	}

	/** The body gives another operation ID than the path, and a change of 1 operation keeps the ID. */
	record OtherId() implements OperationMerge {

	}

	/**
	 * No operation of the invoker has the operation ID of the path. An authentication step is no operation of the
	 * invoker, so its ID is an unknown operation ID too.
	 */
	record UnknownId() implements OperationMerge {

	}

}
