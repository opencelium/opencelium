package io.opencelium.core.secrets;

import java.time.Clock;
import java.util.UUID;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The part of the secret storage that keeps the secrets of the current tenant. Each secret is a tenant document of the
 * database of its tenant, encrypted with the DEK of that tenant, and this class reads, writes and deletes it only
 * through the tenant-document access. The first secret of a tenant makes its DEK.
 * <p>
 * Each operation stops with {@link IllegalArgumentException} before it reads or writes anything when the owner is not
 * the current tenant, so a caller cannot reach a secret of another tenant by naming that tenant.
 */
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

	/** Encrypts the secret with the newest DEK of the tenant and keeps it. */
	SecretReference store(TenantId owner, byte[] plaintext) {
		requireCurrentTenant(owner);
		String id = UUID.randomUUID().toString();
		TenantSecretDocument document = dekAccess.use(owner, (dekVersion, dek) -> TenantSecretDocument
			.of(cipher.encrypt(dek, owner, id, dekVersion, plaintext, clock.instant())));
		documents.insert(document);
		return new SecretReference(owner, id);
	}

	/**
	 * Decrypts the secret with the DEK version that encrypted it.
	 *
	 * @throws IllegalStateException when the current tenant has no secret with the ID of the reference
	 */
	byte[] read(SecretReference reference) {
		requireCurrentTenant(reference.owner());
		TenantSecretDocument document = documents
			.findOne(TenantSecretDocument.class, where(TenantSecretDocument.ID).is(reference.id()))
			.orElseThrow(() -> new IllegalStateException("The secret " + reference + " does not exist."));
		return dekAccess.use(reference.owner(), document.dekVersion(),
				(dekVersion, dek) -> cipher.decrypt(dek, document.toSecretDocument()));
	}

	/** Deletes the secret; a reference that names no secret of the current tenant changes nothing. */
	void delete(SecretReference reference) {
		requireCurrentTenant(reference.owner());
		documents.delete(TenantSecretDocument.class, where(TenantSecretDocument.ID).is(reference.id()));
	}

	/**
	 * @throws io.opencelium.core.tenant.NoCurrentTenantException when no tenant is bound
	 * @throws IllegalArgumentException                           when the owner is not the current tenant
	 */
	private void requireCurrentTenant(TenantId owner) {
		TenantId current = currentTenant.get();
		if (!current.equals(owner)) {
			throw new IllegalArgumentException("The owner '" + owner + "' is not the current tenant '" + current
					+ "': a secret of a tenant is kept only for the current tenant.");
		}
	}

}
