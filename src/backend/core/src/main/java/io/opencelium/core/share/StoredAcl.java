package io.opencelium.core.share;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The owner and the ACL entries of a resource as 1 read gave them: the access rule for the access control, and the
 * entries as stored, for a conditional replace that must find the list unchanged. The text of the value shows no user
 * ID.
 *
 * @param rule    the owner and the ACL entries as the model
 * @param entries the stored ACL entries, in their stored order and with their stored fields
 */
public record StoredAcl(AccessRule rule, List<Document> entries) {

	public StoredAcl {
		entries = List.copyOf(entries);
	}

	/**
	 * @param fields a document with the fields of {@link StoredAclMapping#fields()} as the database gives them back
	 * @return the owner and the ACL entries as the model and as stored
	 * @throws IllegalStateException when a stored entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	public static StoredAcl of(Document fields) {
		return new StoredAcl(StoredAclMapping.toRule(fields), StoredAclMapping.storedEntries(fields));
	}

	@Override
	public String toString() {
		return "StoredAcl[entries=" + entries.size() + "]";
	}

}
