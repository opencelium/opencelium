package io.opencelium.core.connector.store;

import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * A connector of 1 tenant, a tenant document.
 *
 * @param id                  the connector key
 * @param owner               the ID of the OpenCelium user who made the connector
 * @param name                the connector name
 * @param nameKey             the connector name in lower case without a locale
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param values              1 entry for each value
 * @param acl                 the ACL entries
 * @param revision            the revision number
 */
@Document(ConnectorDocument.COLLECTION)
record ConnectorDocument(@Id String id, String tenantId, String owner, String name, String nameKey, String description,
		String invoker, int timeoutSeconds, boolean tlsCertificateCheck, List<StoredValue> values,
		List<org.bson.Document> acl, long revision) implements TenantDocument {

	static final String COLLECTION = "connectors";

	/**
	 * The value of 1 item: the text of a public item, or the secret ID of a protected item.
	 *
	 * @param item     the item name
	 * @param text     the value of a public item; {@code null} for a protected item
	 * @param secretId the ID of the secret of a protected item; {@code null} for a public item
	 */
	record StoredValue(String item, String text, String secretId) {

	}

}
