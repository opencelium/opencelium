package io.opencelium.core.user.store;

/** The result of the make of a local OpenCelium user by an admin. */
public sealed interface UserMakeResult {

	/**
	 * The store made the OpenCelium user.
	 *
	 * @param user the new OpenCelium user
	 */
	record Made(ManagedUser user) implements UserMakeResult {

	}

	/**
	 * Another OpenCelium user of the tenant has the username as its username, or as its email in any letter case. The
	 * store made no user.
	 */
	record UsernameTaken() implements UserMakeResult {

	}

	/**
	 * Another OpenCelium user of the tenant has the email as its email or as its username, in any letter case.
	 * The store made no user.
	 */
	record EmailTaken() implements UserMakeResult {

	}

}
