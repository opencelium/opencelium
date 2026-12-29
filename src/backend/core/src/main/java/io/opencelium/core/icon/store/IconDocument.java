package io.opencelium.core.icon.store;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.icon.IconKind;
import io.opencelium.core.tenant.TenantDocument;

@Document(IconDocument.COLLECTION)
record IconDocument(@Id String id, String tenantId, byte[] png, String fingerprint) implements TenantDocument {

	static final String COLLECTION = "icons";

	static final String ID = "_id";

	static final String PNG = "png";

	static final String FINGERPRINT = "fingerprint";

	static String idOf(IconKind kind, String subjectId) {
		return kind.pathSegment() + ":" + subjectId;
	}

	/** Without the PNG: it is the picture of a person. */
	@Override
	public String toString() {
		return "IconDocument[id=" + id + ", fingerprint=" + fingerprint + "]";
	}

}
