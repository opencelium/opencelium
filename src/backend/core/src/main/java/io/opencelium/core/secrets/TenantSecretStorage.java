package io.opencelium.core.secrets;

import java.time.Clock;
import java.util.UUID;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

final class TenantSecretStorage {

	private final CurrentTenant currentTenant;

	private final TenantDocuments documents;

	private final DekAccess dekAccess;

	private final SecretCipher cipher;

	private final Clock clock;

	TenantSecretStorage(CurrentTenant currentTenant, TenantDocuments documents, DekAccess dekAccess,
			SecretCipher cipher, Clock clock) {
		this.currentTenant = currentTenant;
		this.documents = documents;
		this.dekAccess = dekAccess;
		this.cipher = cipher;
		this.clock = clock;
	}

	SecretReference store(TenantId owner, byte[] plaintext) {
		requireCurrentTenant(owner);
		String id = UUID.randomUUID().toString();
		TenantSecretDocument document = dekAccess.use(owner, (dekVersion, dek) -> TenantSecretDocument
			.of(cipher.encrypt(dek, owner, id, dekVersion, plaintext, clock.instant())));
		documents.insert(document);
		return new SecretReference(owner, id);
	}

	byte[] read(SecretReference reference) {
		requireCurrentTenant(reference.owner());
		TenantSecretDocument document = documents
			.findOne(TenantSecretDocument.class, where(TenantSecretDocument.ID).is(reference.id()))
			.orElseThrow(() -> new IllegalStateException("The secret " + reference + " does not exist."));
		return dekAccess.use(reference.owner(), document.dekVersion(),
				(dekVersion, dek) -> cipher.decrypt(dek, document.toSecretDocument()));
	}

	void delete(SecretReference reference) {
		requireCurrentTenant(reference.owner());
		documents.delete(TenantSecretDocument.class, where(TenantSecretDocument.ID).is(reference.id()));
	}

	private void requireCurrentTenant(TenantId owner) {
		TenantId current = currentTenant.get();
		if (!current.equals(owner)) {
			throw new IllegalArgumentException("The owner '" + owner + "' is not the current tenant '" + current
					+ "': a secret of a tenant is kept only for the current tenant.");
		}
	}

}
