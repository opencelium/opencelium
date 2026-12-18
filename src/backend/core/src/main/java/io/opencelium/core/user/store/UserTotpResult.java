package io.opencelium.core.user.store;

import java.util.List;

import io.opencelium.common.secret.SecretReference;

/** The result of the removal of the TOTP data of an OpenCelium user by an admin. */
public sealed interface UserTotpResult {

	/**
	 * The store removed the TOTP data from the user document, for TOTP on and for a setup that is not confirmed. The
	 * secrets that the removed TOTP data referred to are still in the secret storage: the caller deletes them.
	 *
	 * @param userId  the user ID of the OpenCelium user as the user document holds it, which can differ in letter case
	 *                from the text that the caller gave
	 * @param secrets the secret reference of the TOTP secret and of each recovery code that was unused in the removed
	 *                TOTP data; exactly the references of the data that this removal took away
	 */
	record Removed(String userId, List<SecretReference> secrets) implements UserTotpResult {

		public Removed {
			secrets = List.copyOf(secrets);
		}

	}

	/** The OpenCelium user exists and has no TOTP data. The store changed nothing. */
	record NoTotpData() implements UserTotpResult {

	}

	/** The current tenant has no OpenCelium user with the user ID. The store changed nothing. */
	record NotFound() implements UserTotpResult {

	}

}
