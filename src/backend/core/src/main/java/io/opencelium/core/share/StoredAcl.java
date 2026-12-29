package io.opencelium.core.share;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The owner and the ACL entries of a resource from 1 read: as the model for the access control, and as stored for a
 * conditional replace that must find the list unchanged. The text of the value shows no user ID.
 */
public record StoredAcl(AccessRule rule, List<Document> entries) {

	public StoredAcl {
		entries = List.copyOf(entries);
	}

	/**
	 * @param fields has the fields of {@link StoredAclMapping#fields()}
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
