package io.opencelium.core.user;

/** The result of the change of the own password of a local OpenCelium user. */
public sealed interface OwnPasswordResult {

	/** The user document holds the hash of the new password. No other field changed. */
	record Changed() implements OwnPasswordResult {

	}

	/** The current tenant has no OpenCelium user with the user ID. Nothing changed. */
	record UserNotFound() implements OwnPasswordResult {

	}

	/**
	 * The OpenCelium user does not keep its password in core only: it has no password hash, or a link to an LDAP
	 * directory or to an IdP. Nothing changed.
	 */
	record NotLocal() implements OwnPasswordResult {

	}

	/** The OpenCelium user is locked. Nothing changed. */
	record Locked() implements OwnPasswordResult {

	}

	/** The current password is not the password of the OpenCelium user. Nothing changed. */
	record WrongPassword() implements OwnPasswordResult {

	}

}
