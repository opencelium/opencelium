package io.opencelium.core.variables.store;

import java.util.List;
import java.util.Locale;

import org.springframework.data.annotation.Id;
import org.springframework.data.convert.ValueConverter;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * A global variable of 1 tenant, a tenant document. The components {@code owner} and {@code acl} have the names of the
 * stored form of the access control, which its query condition uses.
 *
 * @param id          the global variable key: a random value that is unique in the tenant, does not change and gives no
 *                    access
 * @param owner       the ID of the OpenCelium user who owns the global variable
 * @param name        the name
 * @param nameKey     the name in lower case, the form in which the names of a tenant differ
 * @param value       the value, a JSON value; the database holds it in the stored form of {@link StoredValueForm}, and
 *                    it holds no field for a JSON {@code null} and for a secret global variable
 * @param secretId    the ID of the secret of the tenant that is the value of a secret global variable; {@code null} for
 *                    one that is not secret, whose document has no such field
 * @param addresses   the addresses that a request can send the secret to, each as {@code scheme://host:port};
 *                    {@code null} for a global variable that is not secret, whose document has no such field
 * @param description the description, or {@code null}
 * @param workflows   the workflow limit: the keys of the only workflows that can use the global variable, also the key of
 *                    a workflow that was deleted later; {@code null} when each workflow can use it, whose document has no
 *                    such field
 * @param acl         the ACL entries; none while only the owner has access
 * @param revision    the revision number: 1 at the make, and 1 more after each change
 */
@Document(GlobalVariableDocument.COLLECTION)
record GlobalVariableDocument(@Id String id, String tenantId, String owner, String name, String nameKey,
		@ValueConverter(StoredValueForm.class) Object value, String secretId, List<String> addresses,
		String description, List<String> workflows, List<org.bson.Document> acl, long revision)
		implements TenantDocument {

	static final String COLLECTION = "global_variables";

	static final String ID = "_id";

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String VALUE = "value";

	static final String SECRET_ID = "secretId";

	static final String ADDRESSES = "addresses";

	static final String DESCRIPTION = "description";

	static final String WORKFLOWS = "workflows";

	static final String REVISION = "revision";

	GlobalVariableDocument {
		addresses = addresses == null ? null : List.copyOf(addresses);
		workflows = workflows == null ? null : List.copyOf(workflows);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/**
	 * @param name a name of a global variable
	 * @return the name key: the name in lower case without a locale
	 */
	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/** @return a copy without the value and the ACL entries, for a list that must hold no large value */
	GlobalVariableDocument withoutValueAndAcl() {
		return new GlobalVariableDocument(id, tenantId, owner, name, nameKey, null, secretId, addresses, description,
				workflows, null, revision);
	}

	/** @return {@code true} for a secret global variable: its value is in the secret storage */
	boolean hasSecret() {
		return secretId != null;
	}

	/**
	 * Without the name, the value, the secret ID, the addresses, the description, the workflow limit and the ACL entries:
	 * a log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "GlobalVariableDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision="
				+ revision + "]";
	}

}
