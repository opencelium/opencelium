package io.opencelium.core.user;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Ends the logins of 1 OpenCelium user of the current tenant: its sessions and its open TOTP logins, with or without
 * 1 session that stays. The user feature declares this contract and the authentication implements it on its session
 * records and its challenge records, because the authentication uses the user feature, and the user feature uses no
 * type of the authentication.
 */
public interface UserSessions {

	/**
	 * Ends each session and each open TOTP login of the OpenCelium user of the current tenant, so that no refresh token
	 * of such a session gives new tokens, and no TOTP challenge that a password gave before the call completes a login.
	 * A session JWT of such a session stays valid until it expires. A local login that checked the password before the
	 * call, and starts its session after the sessions ended, keeps that session. An OpenCelium user without a session
	 * and without an open TOTP login is no error.
	 *
	 * @param userId the user ID of the OpenCelium user
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	void endAll(String userId);

	/**
	 * Ends each session and each open TOTP login of the OpenCelium user of the current tenant, except the 1 session
	 * that the caller keeps, with the same effects as {@link #endAll}. The kept session stays open: its refresh token
	 * still gives new tokens. A session ID that no session of the user has keeps no session, so the call then ends each
	 * session of the user.
	 *
	 * @param userId        the user ID of the OpenCelium user
	 * @param keptSessionId the ID of the session that stays open
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	void endAllExcept(String userId, String keptSessionId);

}
