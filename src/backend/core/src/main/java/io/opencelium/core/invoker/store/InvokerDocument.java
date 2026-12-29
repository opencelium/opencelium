package io.opencelium.core.invoker.store;

import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * The components {@code owner} and {@code acl} must have the names of {@link StoredAclForm}: the queries of the access
 * control use them.
 */
@Document(InvokerDocument.COLLECTION)
record InvokerDocument(@Id String id, String tenantId, String owner, String name, String nameKey, long revision,
		List<org.bson.Document> acl, org.bson.Document invoker) implements TenantDocument {

	static final String COLLECTION = "invokers";

	static final String ID = "_id";

	static final String OWNER = StoredAclForm.OWNER;

	static final String ACL = StoredAclForm.ACL;

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String REVISION = "revision";

	static final String INVOKER = "invoker";

	InvokerDocument {
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/**
	 * Without the name, the ACL entries and the parts: a log line can show this text, and the parts can hold a
	 * credential.
	 */
	@Override
	public String toString() {
		return "InvokerDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

}
