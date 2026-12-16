package io.opencelium.core.connector.store;

import java.util.List;
import java.util.Locale;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * A connector of 1 tenant, a tenant document. The values are a list of entries, 1 for each value, and an item name is
 * the content of an entry and never the name of a field, because MongoDB reads {@code .} and {@code $} in a field name.
 * The components {@code owner} and {@code acl} have the names of the stored form of the access control, which its
 * query condition uses.
 *
 * @param id                  the connector key: a random value that is unique in the tenant, does not change and gives
 *                            no access
 * @param owner               the ID of the OpenCelium user who made the connector
 * @param name                the connector name
 * @param nameKey             the connector name in lower case without a locale, the form in which the connector names
 *                            of 1 owner differ
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param values              1 entry for each value
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port}, each 1 time;
 *                            empty for a connector that was made before the connector had them
 * @param acl                 the ACL entries of the connector; none while only the owner has access
 * @param revision            the revision number: 1 at the make
 */
@Document(ConnectorDocument.COLLECTION)
record ConnectorDocument(@Id String id, String tenantId, String owner, String name, String nameKey, String description,
		String invoker, int timeoutSeconds, boolean tlsCertificateCheck, List<StoredValue> values,
		List<String> addresses, List<org.bson.Document> acl, long revision) implements TenantDocument {

	static final String COLLECTION = "connectors";

	static final String ID = "_id";

	static final String OWNER = StoredAclForm.OWNER;

	static final String ACL = StoredAclForm.ACL;

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String DESCRIPTION = "description";

	static final String INVOKER = "invoker";

	static final String TIMEOUT_SECONDS = "timeoutSeconds";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String VALUES = "values";

	static final String ADDRESSES = "addresses";

	static final String REVISION = "revision";

	ConnectorDocument {
		values = values == null ? List.of() : List.copyOf(values);
		addresses = addresses == null ? List.of() : List.copyOf(addresses);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/**
	 * @param name a connector name
	 * @return the name key of the connector name: the name in lower case without a locale
	 */
	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/**
	 * Without the name, the description, the values, the addresses and the ACL entries: a log line can show the text of
	 * a record, and the values are the credentials and the addresses of an external system.
	 */
	@Override
	public String toString() {
		return "ConnectorDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

	/**
	 * The value of 1 item: the text of a public item, or the secret ID of a protected item.
	 *
	 * @param item     the item name
	 * @param text     the value of a public item; {@code null} for a protected item
	 * @param secretId the ID of the secret of a protected item; {@code null} for a public item
	 */
	record StoredValue(String item, String text, String secretId) {

		/** Without the text: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredValue[item=" + item + "]";
		}

	}

}
