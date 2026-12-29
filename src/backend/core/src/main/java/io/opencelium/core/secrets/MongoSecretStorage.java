package io.opencelium.core.secrets;

import java.time.Clock;
import java.util.UUID;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.StoredDocuments;
import io.opencelium.core.secrets.keys.DekAccess;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The secret provider of core. The owner of a secret selects where it is kept. A secret of the installation, with the
 * owner {@code system}, is 1 document of the {@code secrets} collection of the database that the yml file names,
 * encrypted with the system DEK; this class keeps it with its own template, because it belongs to no tenant. A secret
 * of a tenant goes to {@link TenantSecretStorage}, which keeps it as a tenant document under the DEK of that tenant.
 */
final class MongoSecretStorage implements SecretProvider {

	private static final String TENANT_ID = "tenantId";

	private final MongoTemplate mongo;

	private final TenantSecretStorage tenantSecrets;

	private final DekAccess dekAccess;

	private final SecretCipher cipher;

	private final Clock clock;

	MongoSecretStorage(MongoTemplate mongo, TenantSecretStorage tenantSecrets, DekAccess dekAccess,
			SecretCipher cipher, Clock clock) {
		this.mongo = mongo;
		this.tenantSecrets = tenantSecrets;
		this.dekAccess = dekAccess;
		this.cipher = cipher;
		this.clock = clock;
	}

	@Override
	public SecretReference store(TenantId owner, byte[] plaintext) {
		if (!isInstallation(owner)) {
			return tenantSecrets.store(owner, plaintext);
		}
		String id = UUID.randomUUID().toString();
		SecretDocument document = dekAccess.use(owner,
				(dekVersion, dek) -> cipher.encrypt(dek, owner, id, dekVersion, plaintext, clock.instant()));
		mongo.insert(document);
		return new SecretReference(owner, id);
	}

	@Override
	public byte[] read(SecretReference reference) {
		if (!isInstallation(reference.owner())) {
			return tenantSecrets.read(reference);
		}
		Document stored = mongo.findOne(of(reference), Document.class, SecretDocument.COLLECTION);
		if (stored == null) {
			throw new IllegalStateException("The secret " + reference + " does not exist.");
		}
		SecretDocument document = StoredDocuments.read(mongo.getConverter(), SecretDocument.class, stored);
		return dekAccess.use(reference.owner(), document.dekVersion(), (dekVersion, dek) -> cipher.decrypt(dek, document));
	}

	@Override
	public void delete(SecretReference reference) {
		if (!isInstallation(reference.owner())) {
			tenantSecrets.delete(reference);
			return;
		}
		mongo.remove(of(reference), SecretDocument.class);
	}

	private static boolean isInstallation(TenantId owner) {
		return TenantId.SYSTEM.equals(owner);
	}

	private static Query of(SecretReference reference) {
		return Query.query(where("_id").is(reference.id()).and(TENANT_ID).is(reference.owner().value()));
	}

}
