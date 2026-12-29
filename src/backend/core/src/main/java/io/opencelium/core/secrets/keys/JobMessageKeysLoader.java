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

	JobMessageKeysLoader(MongoTemplate mongo, JobMessageKeyCipher cipher, SigningKeyLoader signingKeyLoader,
			DekAccess dekAccess, Clock clock) {
		this.mongo = mongo;
		this.cipher = cipher;
		this.signingKeyLoader = signingKeyLoader;
		this.dekAccess = dekAccess;
		this.clock = clock;
	}

	@Override
	public void afterSingletonsInstantiated() {
		// First, because on a new installation it makes the system data key that encrypts the key pairs.
		signingKeyLoader.ensureLoaded();
		keyPairs = load();
		log.info("Key pairs of the job messages loaded: " + keyPairs.values());
	}

	/** The loader owns the key pair and closes it when core stops: a caller must not close it. */
	JobMessageKeyPair keyPair(JobMessageKeyPurpose purpose) {
		JobMessageKeyPair keyPair = keyPairs.get(purpose);
		if (keyPair == null) {
			throw new IllegalStateException("The key pairs of the job messages are not loaded yet.");
		}
		return keyPair;
	}

	Map<JobMessageKeyPurpose, JobMessageKeyPair> load() {
		mongo.indexOps(EncryptedJobMessageKey.class)
				.createIndex(new Index().on(EncryptedJobMessageKey.PURPOSE, Sort.Direction.ASC)
						.on(EncryptedJobMessageKey.VERSION, Sort.Direction.ASC).unique().named(INDEX));
		return dekAccess.use(TenantId.SYSTEM, (dekVersion, systemDek) -> load(systemDek));
	}

	@Override
	public void close() {
		keyPairs.values().forEach(JobMessageKeyPair::close);
	}

	private Map<JobMessageKeyPurpose, JobMessageKeyPair> load(byte[] systemDek) {
		Map<JobMessageKeyPurpose, JobMessageKeyPair> loaded = new EnumMap<>(JobMessageKeyPurpose.class);
		try {
			// The stored key pairs first: one that does not decrypt must stop the start before core stores a new one.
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
	 * Reads each document: a query by the purpose does not find one with a damaged purpose, and core would then replace
	 * that key pair without an error.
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
