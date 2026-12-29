package io.opencelium.core.user;

public interface UserSessions {

	/**
	 * Must also end the open TOTP logins: a TOTP challenge of an old password must not complete a login. A session JWT
	 * stays valid until it expires, and a login that runs at the same time can still start a session after the call.
	 */
	void endAll(String userId);

	void endAllExcept(String userId, String keptSessionId);

}
