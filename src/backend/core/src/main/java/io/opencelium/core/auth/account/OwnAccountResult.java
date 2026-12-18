package io.opencelium.core.auth.account;

/** The result of the change of the own password or of the own email. */
sealed interface OwnAccountResult {

	/** The change is written. */
	record Changed() implements OwnAccountResult {

	}

	/**
	 * Core refused the change: the user document and the sessions stay.
	 *
	 * @param refusal why core refused it
	 * @param reason  the reason for the log, with the ID of the OpenCelium user when core knows it; never a password, an
	 *                email or a token
	 */
	record Refused(Refusal refusal, String reason) implements OwnAccountResult {

	}

	/** Why core refused the change. */
	enum Refusal {

		/** The user does not keep its password and email in core only, or the deployment mode is cloud. */
		NOT_LOCAL_USER,

		/** The new password breaks a password rule. */
		INVALID_PASSWORD,

		/** The new email has not the form of an email. */
		INVALID_EMAIL,

		/** The current password is not the password of the user. */
		WRONG_PASSWORD,

		/** The user of the session does not exist any more. */
		USER_DELETED,

		/** The user is locked. */
		USER_LOCKED,

		/** Another user has the new email as its email or as its username. */
		EMAIL_TAKEN

	}

}
