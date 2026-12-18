package io.opencelium.core.user;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Ends the logins of 1 OpenCelium user of the current tenant: its sessions and its open TOTP logins. The user feature
 * declares this contract and the authentication implements it on its session records and its challenge records,
 * because the authentication uses the user feature, and the user feature uses no type of the authentication.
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

}
