package io.opencelium.core.variables.store;

import io.opencelium.core.variables.use.UsingWorkflows;

/** The result of the delete of a global variable. Core deletes nothing for each result other than {@link Deleted}. */
public sealed interface DeleteResult {

	/** Core deleted the global variable. */
	record Deleted() implements DeleteResult {

	}

	/**
	 * No global variable of the current tenant has the key, or the sender has no access level on it. The 2 cases are 1
	 * result, so that the caller cannot tell them apart.
	 */
	record NotFound() implements DeleteResult {

	}

	/**
	 * A workflow of the current tenant uses the global variable.
	 *
	 * @param workflows each workflow that uses it: named when the sender can read it, or only counted
	 */
	record InUse(UsingWorkflows workflows) implements DeleteResult {

	}

}
