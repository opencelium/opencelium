package io.opencelium.core.workers.list;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/// Data of the installation: a worker belongs to no tenant. The 2 keys are the public keys of the worker.
@Document(WorkerDocument.COLLECTION)
record WorkerDocument(@Id String id, String name, String version, byte[] encryptionKey, byte[] verificationKey,
		long number, Instant lastHeartbeatAt, Instant expiresAt) {

	static final String COLLECTION = "workers";

	static final String ID = "_id";

	static final String NAME = "name";

	static final String VERSION = "version";

	static final String ENCRYPTION_KEY = "encryptionKey";

	static final String VERIFICATION_KEY = "verificationKey";

	static final String NUMBER = "number";

	static final String LAST_HEARTBEAT_AT = "lastHeartbeatAt";

	static final String EXPIRES_AT = "expiresAt";

}
