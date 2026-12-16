package io.opencelium.core.settings;

import org.bson.Document;
import org.springframework.data.annotation.Id;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocument;

/**
 * The tenant settings of 1 tenant: a tenant document with 1 field for each value that is different from its default,
 * under the path of its setting key, the same form as the document of the installation settings. A secret setting and
 * the secret field of a list item hold a secret reference and never the secret.
 *
 * @param id       the ID of the document, which is the tenant ID, so that a read finds the 1 document of a tenant by its
 *                 ID and the collection needs no index
 * @param tenantId the tenant that owns the settings
 * @param values   the database values by setting key: {@code team.colour} is the field {@code colour} of the
 *                 subdocument {@code team}
 */
@org.springframework.data.mongodb.core.mapping.Document(TenantSettingsDocument.COLLECTION)
record TenantSettingsDocument(@Id String id, String tenantId, Document values) implements TenantDocument {

	/** The collection of the tenant settings. */
	static final String COLLECTION = "tenant_settings";

	/** The field of the document ID in each document. */
	static final String ID = "_id";

	/** The field with the database values. */
	static final String VALUES = "values";

	/** The document of a tenant that has no value yet. */
	static TenantSettingsDocument empty(TenantId tenant) {
		return new TenantSettingsDocument(tenant.value(), tenant.value(), new Document());
	}

	/** The ID and the tenant; never the values. */
	@Override
	public String toString() {
		return "TenantSettingsDocument[id=" + id + ", tenant=" + tenantId + "]";
	}

}
