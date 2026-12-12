package io.opencelium.core.invoker.store;

import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * An invoker of 1 tenant, a tenant document. The parts of the invoker are in 1 field with the stored form of
 * {@link InvokerStorageMapping}, so that no field of an optional part meets a field of the document. The components
 * {@code owner} and {@code acl} have the names of the stored form of the access control, which its query condition
 * uses.
 *
 * @param id       the invoker key: a random value that is unique in the tenant, does not change and gives no access
 * @param owner    the ID of the OpenCelium user who uploaded the invoker
 * @param name     the invoker name: the name of the file, or the name of the file with {@code _} and a number when
 *                 the owner used the name already; the parts hold the same name
 * @param nameKey  the invoker name in lower case without a locale, the form in which the invoker names of 1 owner
 *                 differ
 * @param revision the number of the version of the invoker: 1 at the first upload, and each replace adds 1
 * @param acl      the ACL entries of the invoker; none while only the owner has access
 * @param invoker  the parts of the invoker, in the stored form of the invoker model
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
	 * Without the invoker name, the ACL entries and the parts of the invoker: a log line can show the text of a record,
	 * and the parts hold each value of the file, which can be a credential.
	 */
	@Override
	public String toString() {
		return "InvokerDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

}
