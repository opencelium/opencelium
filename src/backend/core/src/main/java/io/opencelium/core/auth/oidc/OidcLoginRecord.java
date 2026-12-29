package io.opencelium.core.auth.oidc;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/** The PKCE verifier needs no encryption: it gives no access without the code of the IdP and the client secret. */
@Document(OidcLoginRecord.COLLECTION)
record OidcLoginRecord(@Id String id, String tenantId, String providerId, String state, String nonce,
		String codeVerifier, String loginVerifierHash, Instant expiresAt) implements TenantDocument {

	static final String COLLECTION = "oidc_logins";

	static final String ID = "_id";

	static final String STATE = "state";

	static final String PROVIDER_ID = "providerId";

	static final String EXPIRES_AT = "expiresAt";

	static final Duration LIFE = Duration.ofMinutes(10);

}
