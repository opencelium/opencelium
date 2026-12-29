package io.opencelium.core.settings;

import org.bson.Document;
import org.springframework.data.annotation.Id;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocument;

@org.springframework.data.mongodb.core.mapping.Document(TenantSettingsDocument.COLLECTION)
record TenantSettingsDocument(@Id String id, String tenantId, Document values) implements TenantDocument {

	static final String COLLECTION = "tenant_settings";

	static final String ID = "_id";

	static final String VALUES = "values";

	static TenantSettingsDocument empty(TenantId tenant) {
		return new TenantSettingsDocument(tenant.value(), tenant.value(), new Document());
	}

	/** Without the values: a log line can show this text. */
	@Override
	public String toString() {
		return "TenantSettingsDocument[id=" + id + ", tenant=" + tenantId + "]";
	}

}
