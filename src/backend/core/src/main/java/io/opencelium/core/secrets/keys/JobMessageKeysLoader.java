package io.opencelium.core.secrets.keys;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.StoredDocuments;

/**
 * Puts the 2 key pairs of the job messages into memory at the start, after the signing key. It generates and stores
 * each key pair that does not exist; at each later start, and in each other core instance, it reads the same key pairs.
 * A unique index accepts 1 document for each purpose and version, so when 2 core instances start on an empty database
 * at the same time, the one whose insert fails reads the stored document.
 */
final class JobMessageKeysLoader implements SmartInitializingSingleton, AutoCloseable {

	private static final int INITIAL_VERSION = 1;

	private static final String INDEX = "purpose_version_unique";

	private static final Log log = LogFactory.getLog(JobMessageKeysLoader.class);

	private final MongoTemplate mongo;

	private final JobMessageKeyCipher cipher;

	private final SigningKeyLoader signingKeyLoader;

	private final DekAccess dekAccess;

	private final Clock clock;

	private volatile Map<JobMessageKeyPurpose, JobMessageKeyPair> keyPairs = Map.of();

	/** @param mongo the template of the database that the yml file names */
	JobMessageKeysLoader(MongoTemplate mongo, JobMessageKeyCipher cipher, SigningKeyLoader signingKeyLoader,
			DekAccess dekAccess, Clock clock) {
		this.mongo = mongo;
		this.cipher = cipher;
		this.signingKeyLoader = signingKeyLoader;
		this.dekAccess = dekAccess;
		this.clock = clock;
	}

	/** The signing-key loader first: on a new installation it makes the system data key that encrypts the key pairs. */
	@Override
	public void afterSingletonsInstantiated() {
		signingKeyLoader.ensureLoaded();
		keyPairs = load();
		log.info("Key pairs of the job messages loaded: " + keyPairs.values());
	}

	/**
	 * The key pair that the start loaded. The loader owns it and zeroes its private key when core stops: a caller never
	 * closes it.
	 */
	JobMessageKeyPair keyPair(JobMessageKeyPurpose purpose) {
		JobMessageKeyPair keyPair = keyPairs.get(purpose);
		if (keyPair == null) {
			throw new IllegalStateException("The key pairs of the job messages are not loaded yet.");
		}
		return keyPair;
	}

	/**
	 * Reads the newest key pair of each purpose, and generates and stores each one that does not exist.
	 *
	 * @return a new in-memory copy of each stored key pair; the caller closes them
	 * @throws KeyStartupException when a stored private key does not decrypt or a document is damaged
	 */
	Map<JobMessageKeyPurpose, JobMessageKeyPair> load() {
		mongo.indexOps(EncryptedJobMessageKey.class)
				.createIndex(new Index().on(EncryptedJobMessageKey.PURPOSE, Sort.Direction.ASC)
						.on(EncryptedJobMessageKey.VERSION, Sort.Direction.ASC).unique().named(INDEX));
		return dekAccess.use(TenantId.SYSTEM, (dekVersion, systemDek) -> load(systemDek));
	}

	/** Zeroes the private keys when core stops. */
	@Override
	public void close() {
		keyPairs.values().forEach(JobMessageKeyPair::close);
	}

	/** The stored key pairs first: one that does not decrypt stops the start before core stores a new one. */
	private Map<JobMessageKeyPurpose, JobMessageKeyPair> load(byte[] systemDek) {
		Map<JobMessageKeyPurpose, JobMessageKeyPair> loaded = new EnumMap<>(JobMessageKeyPurpose.class);
		try {
			newestStored().forEach((purpose, stored) -> loaded.put(purpose, decrypt(systemDek, stored)));
			addMissing(systemDek, loaded);
			return loaded;
		}
		catch (RuntimeException ex) {
			loaded.values().forEach(JobMessageKeyPair::close);
			throw ex;
		}
	}

	private void addMissing(byte[] systemDek, Map<JobMessageKeyPurpose, JobMessageKeyPair> loaded) {
		List<JobMessageKeyPurpose> generated = new ArrayList<>();
		for (JobMessageKeyPurpose purpose : JobMessageKeyPurpose.values()) {
			if (loaded.containsKey(purpose)) {
				continue;
			}
			EncryptedJobMessageKey stored;
			try {
				stored = insertNew(systemDek, purpose);
				generated.add(purpose);
			}
			catch (DuplicateKeyException ex) {
				// Another core instance stored its key pair first.
				stored = newestStored().get(purpose);
			}
			loaded.put(purpose, decrypt(systemDek, stored));
		}
		if (!generated.isEmpty()) {
			log.info("Generated new key pairs of the job messages of this installation: " + generated + " (version "
					+ INITIAL_VERSION + ")");
		}
	}

	private EncryptedJobMessageKey insertNew(byte[] systemDek, JobMessageKeyPurpose purpose) {
		try (JobMessageKeyPair keyPair = JobMessageKeyPair.generate(purpose, INITIAL_VERSION)) {
			return mongo.insert(cipher.encrypt(systemDek, keyPair, clock.instant()));
		}
	}

	/**
	 * The newest stored document of each purpose. It examines each document of the collection: a query by the purpose
	 * does not find a document whose purpose is damaged, and core would replace that key pair without a message.
	 */
	private Map<JobMessageKeyPurpose, EncryptedJobMessageKey> newestStored() {
		Map<JobMessageKeyPurpose, EncryptedJobMessageKey> newest = new EnumMap<>(JobMessageKeyPurpose.class);
		for (Document document : mongo.findAll(Document.class, EncryptedJobMessageKey.COLLECTION)) {
			EncryptedJobMessageKey stored = read(document);
			newest.merge(stored.purpose(), stored, (one, other) -> one.version() > other.version() ? one : other);
		}
		return newest;
	}

	private EncryptedJobMessageKey read(Document document) {
		try {
			var stored = StoredDocuments.read(mongo.getConverter(), EncryptedJobMessageKey.class, document);
			cipher.requireComplete(stored);
			return stored;
		}
		catch (MappingException | IllegalArgumentException ex) {
			throw KeyStartupException.jobMessageKeys(ex.getMessage());
		}
	}

	/** Core generates no new key pair on its own: an engine that has the old one would refuse each job message. */
	private JobMessageKeyPair decrypt(byte[] systemDek, EncryptedJobMessageKey stored) {
		try {
			return cipher.decrypt(systemDek, stored);
		}
		catch (WrongKeyException ex) {
			throw KeyStartupException.jobMessageKeys("The stored private key of the job messages (purpose "
					+ stored.purpose() + ", version " + stored.version() + ") does not decrypt with the system data key"
					+ " of this installation: the document was changed, or another system data key encrypted it.");
		}
	}

}
