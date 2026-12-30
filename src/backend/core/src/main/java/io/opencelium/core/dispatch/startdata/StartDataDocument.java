package io.opencelium.core.dispatch.startdata;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/// The document ID is the run ID.
@Document(StartDataDocument.COLLECTION)
record StartDataDocument(@Id String id, String tenantId, int dekVersion, byte[] iv, byte[] ciphertext,
		@Indexed(name = "expiresAt", expireAfter = "0s") Instant expiresAt) implements TenantDocument {

	static final String COLLECTION = "run_start_data";

	static final String ID = "_id";

}
