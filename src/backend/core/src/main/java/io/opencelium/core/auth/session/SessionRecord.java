package io.opencelium.core.auth.session;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * {@code tokenId} and {@code codeId} are no secrets: they give no access without the signature of core. {@code codeId}
 * is {@code null} for a session without a login code and after the exchange.
 */
@Document(SessionRecord.COLLECTION)
record SessionRecord(@Id String id, String tenantId, String userId, String tokenId, String codeId,
		Instant startedAt, Instant endsAt) implements TenantDocument {

	static final String COLLECTION = "sessions";

	static final String ID = "_id";

	static final String USER_ID = "userId";

	static final String TOKEN_ID = "tokenId";

	static final String CODE_ID = "codeId";

	static final String ENDS_AT = "endsAt";

}
