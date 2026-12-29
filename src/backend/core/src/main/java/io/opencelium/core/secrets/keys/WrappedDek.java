package io.opencelium.core.secrets.keys;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/** Without this document, no secret of its owner decrypts. A database backup from before a delete still holds it. */
@Document(WrappedDek.COLLECTION)
@CompoundIndex(name = WrappedDek.INDEX, def = "{ tenantId: 1, dekVersion: 1 }", unique = true)
public record WrappedDek(@Id String id, String tenantId, String rootKeyId, int dekVersion, byte[] iv,
		byte[] ciphertext, Instant createdAt) implements TenantDocument {

	public static final String COLLECTION = "keys";

	static final String DEK_VERSION = "dekVersion";

	static final String CREATED_AT = "createdAt";

	/** The signing-key loader makes the same index at the start: a change of the fields needs the same change there. */
	static final String INDEX = "tenantId_dekVersion_unique";

	@Override
	public String toString() {
		return "WrappedDek[id=" + id + ", tenant=" + tenantId + ", rootKeyId=" + rootKeyId + ", dekVersion="
				+ dekVersion + "]";
	}

}
