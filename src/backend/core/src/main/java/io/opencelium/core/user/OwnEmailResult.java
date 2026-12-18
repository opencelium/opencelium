package io.opencelium.core.user;

/** The result of the change of the own email of a local OpenCelium user. */
public sealed interface OwnEmailResult {

	/** The user document holds the new email in lower case. No other field changed. */
	record Changed() implements OwnEmailResult {

	}

	/** The current tenant has no OpenCelium user with the user ID. Nothing changed. */
	record UserNotFound() implements OwnEmailResult {

	}

	/**
	 * The OpenCelium user does not keep its password in core only: it has no password hash, or a link to an LDAP
	 * directory or to an IdP. Nothing changed.
	 */
	record NotLocal() implements OwnEmailResult {

	}

	/** The OpenCelium user is locked. Nothing changed. */
	record Locked() implements OwnEmailResult {

	}

	/** The current password is not the password of the OpenCelium user. Nothing changed. */
	record WrongPassword() implements OwnEmailResult {

	}

	/**
	 * Another OpenCelium user of the tenant has the new email as its email in any letter case, or as its username.
	 * Nothing changed.
	 */
	record EmailTaken() implements OwnEmailResult {

	}

}
