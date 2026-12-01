package io.opencelium.core.auth.session;

/**
 * A refresh of a session that does not exist any more: the session reached its end, the OpenCelium user logged out,
 * an old refresh token came again, or the OpenCelium user is locked or deleted. Also an exchange of a login code of
 * such a session: a login code that came a second time, or a locked or deleted OpenCelium user. Also a request for the
 * current OpenCelium user with the session JWT of a deleted user.
 */
public final class SessionEndedException extends RuntimeException {

	/**
	 * @param reason the reason, with the IDs of the session and of its user when the refresh or the exchange deleted
	 *               the session record or when the user of a session JWT does not exist; never a token or a login code
	 */
	public SessionEndedException(String reason) {
		super(reason);
	}

}
