package io.opencelium.core.user.admin;

/** The result of the delete of an OpenCelium user by an admin. */
sealed interface DeleteResult {

	/** Core deleted the OpenCelium user and its data. */
	record Deleted() implements DeleteResult {

	}

	/** The current tenant has no OpenCelium user with the user ID of the path. Core changed nothing. */
	record NotFound() implements DeleteResult {

	}

	/** The OpenCelium user of the path is the admin who sends the request. Core changed nothing. */
	record OwnDelete() implements DeleteResult {

	}

	/**
	 * The new owner is no OpenCelium user of the current tenant, or it is the OpenCelium user that the request deletes,
	 * or its user document has a delete mark, so it counts as a deleted user. Core changed nothing.
	 */
	record UnknownNewOwner() implements DeleteResult {

	}

}
