package io.opencelium.core.invoker.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;

/**
 * The owner and the ACL entries of an invoker as 1 read gave them: the access rule for the access control, and the
 * entries as stored, for a write that must find the list unchanged. The text of the value shows no user ID.
 *
 * @param rule    the owner and the ACL entries as the model
 * @param entries the stored ACL entries, in their stored order and with their stored fields
 */
record StoredAccess(AccessRule rule, List<Document> entries) {

	StoredAccess {
		entries = List.copyOf(entries);
	}

	/** @param fields a document with the fields of {@link AclStorageMapping#fields()} as the database gives them back */
	static StoredAccess of(Document fields) {
		return new StoredAccess(AclStorageMapping.toRule(fields), AclStorageMapping.storedEntries(fields));
	}

	@Override
	public String toString() {
		return "StoredAccess[entries=" + entries.size() + "]";
	}

}
