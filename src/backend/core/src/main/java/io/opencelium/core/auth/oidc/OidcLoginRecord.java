package io.opencelium.core.auth.oidc;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * The state of 1 OIDC login that the browser started and the IdP has not answered yet, a tenant document of the
 * tenant of the login. It holds what core must find again when the IdP answers: the state that names the record, the
 * nonce that the ID token must have, the PKCE verifier for the token request, and the hash of the login verifier that
 * the HTTP client gave at the start. It holds no client secret, no token and no code of the IdP, and the PKCE verifier
 * gives no access without them. MongoDB removes a record after its end ({@link OidcLoginIndexes}), and core removes the
 * oldest record when too many logins started ({@link OidcStartedLogins}).
 *
 * @param providerId        the provider ID of the OIDC provider whose login page the browser got; the IdP answers at
 *                          the redirect URI of that OIDC provider only
 */
@Document(OidcLoginRecord.COLLECTION)
record OidcLoginRecord(@Id String id, String tenantId, String providerId, String state, String nonce,
		String codeVerifier, String loginVerifierHash, Instant expiresAt) implements TenantDocument {

	static final String COLLECTION = "oidc_logins";

	static final String ID = "_id";

	static final String STATE = "state";

	static final String PROVIDER_ID = "providerId";

	static final String EXPIRES_AT = "expiresAt";

	/** The time from the start of a login to its end; a fixed value of the code. */
	static final Duration LIFE = Duration.ofMinutes(10);

}
