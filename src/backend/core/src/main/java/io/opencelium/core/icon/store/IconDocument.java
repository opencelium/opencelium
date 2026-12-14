package io.opencelium.core.icon.store;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.icon.IconKind;
import io.opencelium.core.tenant.TenantDocument;

/**
 * The icon of 1 subject, a tenant document. The ID holds the kind and the subject, so that each subject has 1 icon at
 * most and no index is necessary. The PNG is the clean copy that core made, never the upload.
 *
 * @param id          the name of the kind in the path of the endpoint, a colon and the ID of the subject, for example
 *                    {@code users:6f1c2a}
 * @param fingerprint the fingerprint of the PNG
 */
@Document(IconDocument.COLLECTION)
record IconDocument(@Id String id, String tenantId, byte[] png, String fingerprint) implements TenantDocument {

	static final String COLLECTION = "icons";

	static final String ID = "_id";

	static final String PNG = "png";

	static final String FINGERPRINT = "fingerprint";

	/** @return the ID of the icon document of the subject */
	static String idOf(IconKind kind, String subjectId) {
		return kind.pathSegment() + ":" + subjectId;
	}

	/** Without the PNG: it is the picture of a person. */
	@Override
	public String toString() {
		return "IconDocument[id=" + id + ", fingerprint=" + fingerprint + "]";
	}

}
