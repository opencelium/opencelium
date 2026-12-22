package io.opencelium.core.variables.store;

import io.opencelium.core.variables.shared.GlobalVariableView;

/** The result of the write of a changed global variable. Core keeps the change only for {@link Updated}. */
public sealed interface UpdateResult {

	/**
	 * Core kept the change.
	 *
	 * @param variable the read form of the changed global variable for the sender, with the next revision number
	 */
	record Updated(GlobalVariableView variable) implements UpdateResult {

	}

	/**
	 * Another global variable of the tenant has the new name, not case-sensitive, also one without access for the
	 * sender.
	 */
	record NameInUse() implements UpdateResult {

	}

	/** No global variable of the current tenant has the key now, or the sender has no access level on it any more. */
	record NotFound() implements UpdateResult {

	}

	/** The stored revision number is not the one that the caller read: another write changed the global variable. */
	record RevisionMismatch() implements UpdateResult {

	}

}
