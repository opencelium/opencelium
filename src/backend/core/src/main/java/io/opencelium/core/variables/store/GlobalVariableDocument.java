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
 *                    it holds no field for a JSON {@code null}
 * @param description the description, or {@code null}
 * @param acl         the ACL entries; none while only the owner has access
 * @param revision    the revision number: 1 at the make, and 1 more after each change
 */
@Document(GlobalVariableDocument.COLLECTION)
record GlobalVariableDocument(@Id String id, String tenantId, String owner, String name, String nameKey,
		@ValueConverter(StoredValueForm.class) Object value, String description, List<org.bson.Document> acl,
		long revision) implements TenantDocument {

	static final String COLLECTION = "global_variables";

	static final String ID = "_id";

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String VALUE = "value";

	static final String DESCRIPTION = "description";

	static final String REVISION = "revision";

	GlobalVariableDocument {
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/**
	 * @param name a name of a global variable
	 * @return the name key: the name in lower case without a locale
	 */
	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/** Without the name, the value, the description and the ACL entries: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision="
				+ revision + "]";
	}

}
