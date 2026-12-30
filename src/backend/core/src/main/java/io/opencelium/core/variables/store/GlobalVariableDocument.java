package io.opencelium.core.variables.store;

import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.convert.ValueConverter;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * The components {@code owner} and {@code acl} must have the names of the stored form of the access control, which its
 * query condition uses.
 */
@Document(GlobalVariableDocument.COLLECTION)
record GlobalVariableDocument(@Id String id, String tenantId, String owner, String name, String nameKey,
		@ValueConverter(StoredValueForm.class) Object value, @Nullable String valueId, String secretId,
		List<String> addresses, String description, List<String> workflows, List<org.bson.Document> acl, long revision)
		implements TenantDocument {

	static final String COLLECTION = "global_variables";

	static final String ID = "_id";

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String VALUE = "value";

	static final String VALUE_ID = "valueId";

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

	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	GlobalVariableDocument withoutValueAndAcl() {
		return new GlobalVariableDocument(id, tenantId, owner, name, nameKey, null, valueId, secretId, addresses,
				description, workflows, null, revision);
	}

	boolean hasSecret() {
		return secretId != null;
	}

	/** Without the name, the value and the secret ID: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision="
				+ revision + "]";
	}

}
