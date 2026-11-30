package io.opencelium.core.secrets.keys;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * A data-encryption key (DEK), wrapped under the root key with AES-256-GCM by {@link DekWrapper}. The wrapped DEK of a
 * tenant is a tenant document of the tenant's own database, read and written through the tenant-document access;
 * deleting it makes that tenant's secrets unrecoverable. The DEK access makes it at the first secret of the tenant. The
 * wrapped system DEK, with the tenant ID {@code system}, belongs to the installation and is in the database that the
 * yml file names. At startup {@link KeyStartupCanary} only checks that one unwraps.
 *
 * @param rootKeyId  id of the root key that wrapped it ({@link RootKey#id()}), for root-key rotation
 * @param dekVersion version of the tenant's data key, from 1, for data-key rotation
 * @param iv         12-byte GCM nonce, new for every wrap
 * @param ciphertext the wrapped 32-byte key followed by the 16-byte GCM tag
 */
@Document(WrappedDek.COLLECTION)
public record WrappedDek(@Id String id, String tenantId, String rootKeyId, int dekVersion, byte[] iv,
		byte[] ciphertext, Instant createdAt) implements TenantDocument {

	/** The collection of the wrapped data keys, in each tenant's database. */
	public static final String COLLECTION = "keys";

	/** The field of the DEK version. */
	static final String DEK_VERSION = "dekVersion";

	@Override
	public String toString() {
		return "WrappedDek[id=" + id + ", tenant=" + tenantId + ", rootKeyId=" + rootKeyId + ", dekVersion="
				+ dekVersion + "]";
	}

}
