package io.opencelium.core.workers.list;

import java.time.Instant;

import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.mongodb.core.mapping.Document;

/// Data of the installation: a worker belongs to no tenant. The 2 keys are the public keys of the worker. Only a worker that
/// no admin added has an end time. The core ID is the one in the last heartbeat, and `null` when it had none.
@Document(WorkerDocument.COLLECTION)
record WorkerDocument(@Id String id, String name, String version, byte[] encryptionKey, byte[] verificationKey,
		long number, Instant lastHeartbeatAt, @Nullable Instant expiresAt, @Nullable String coreId) {

	static final String COLLECTION = "workers";

	static final String ID = "_id";

	static final String NAME = "name";

	static final String VERSION = "version";

	static final String ENCRYPTION_KEY = "encryptionKey";

	static final String VERIFICATION_KEY = "verificationKey";

	static final String NUMBER = "number";

	static final String LAST_HEARTBEAT_AT = "lastHeartbeatAt";

	static final String EXPIRES_AT = "expiresAt";

	/// Spring Data finds no constructor of a record with 2 of them without the annotation.
	@PersistenceCreator
	WorkerDocument {
	}

	WorkerDocument(String id, String name, String version, byte[] encryptionKey, byte[] verificationKey, long number,
			Instant lastHeartbeatAt, Instant expiresAt) {
		this(id, name, version, encryptionKey, verificationKey, number, lastHeartbeatAt, expiresAt, null);
	}

}
