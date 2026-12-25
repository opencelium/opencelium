package io.opencelium.core.secrets.keys;

import java.time.Clock;
import java.util.Map;

import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * Puts the 2 key pairs of the job messages into memory at the start, after the signing key. It generates and stores
 * each key pair that does not exist; at each later start, and in each other core instance, it reads the same key pairs.
 */
final class JobMessageKeysLoader {

	private final MongoTemplate mongo;

	private final JobMessageKeyCipher cipher;

	private final DekAccess dekAccess;

	private final Clock clock;

	/** @param mongo the template of the database that the yml file names */
	JobMessageKeysLoader(MongoTemplate mongo, JobMessageKeyCipher cipher, DekAccess dekAccess, Clock clock) {
		this.mongo = mongo;
		this.cipher = cipher;
		this.dekAccess = dekAccess;
		this.clock = clock;
	}

	/**
	 * The key pair that the start loaded. The loader owns it and zeroes its private key when core stops: a caller never
	 * closes it.
	 */
	JobMessageKeyPair keyPair(JobMessageKeyPurpose purpose) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * Reads the newest key pair of each purpose, and generates and stores each one that does not exist.
	 *
	 * @return a new in-memory copy of each stored key pair; the caller closes them
	 * @throws KeyStartupException when a stored private key does not decrypt or a document is damaged
	 */
	Map<JobMessageKeyPurpose, JobMessageKeyPair> load() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
