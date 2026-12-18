package io.opencelium.core.user;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Ends the sessions of 1 OpenCelium user of the current tenant. The user feature declares this contract and the
 * authentication implements it on its session records, because the authentication uses the user feature, and the user
 * feature uses no type of the authentication.
 */
public interface UserSessions {

	/**
	 * Ends each session of the OpenCelium user of the current tenant, so that no refresh token of such a session gives
	 * new tokens. A session JWT of such a session stays valid until it expires. An OpenCelium user without a session is
	 * no error.
	 *
	 * @param userId the user ID of the OpenCelium user
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	void endAll(String userId);

}
