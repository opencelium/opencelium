package io.opencelium.core.connector.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.authz.StoredAclForm.SubjectKind;

/**
 * The access rule of a stored connector, from its owner and its stored ACL entries. The names and the texts of the
 * stored entries are those of the access control. An entry that the class cannot read is an error and never an entry
 * that gives nothing: an ignored entry would change who has access.
 */
final class ConnectorAclMapping {

	private static final String UNREADABLE = "A stored ACL entry of a connector has no known subject kind, no user ID or"
			+ " no known access level.";

	private ConnectorAclMapping() {
	}

	/**
	 * @param owner   the ID of the owner
	 * @param entries the stored entries, in their stored order
	 * @return the owner and the ACL entries in the order of the list
	 * @throws IllegalStateException when a stored entry has no known subject kind, no user ID for a user entry, or no
	 *                               known access level; the text names no stored value
	 */
	static AccessRule toRule(String owner, List<Document> entries) {
		return new AccessRule(owner, entries.stream().map(ConnectorAclMapping::toEntry).toList());
	}

	private static AclEntry toEntry(Document entry) {
		SubjectKind kind = SubjectKind.ofStored(text(entry, StoredAclForm.KIND))
			.orElseThrow(ConnectorAclMapping::unreadable);
		AclSubject subject = switch (kind) {
			case USER -> new AclSubject.User(userId(entry));
			case EVERYONE -> new AclSubject.Everyone();
		};
		AccessLevel level = StoredAclForm.levelOfStored(text(entry, StoredAclForm.LEVEL))
			.orElseThrow(ConnectorAclMapping::unreadable);
		return new AclEntry(subject, level);
	}

	private static String userId(Document entry) {
		String userId = text(entry, StoredAclForm.USER_ID);
		if (userId == null) {
			throw unreadable();
		}
		return userId;
	}

	/** @return the text of the field; {@code null} when the entry has no such field or the field is no text */
	private static String text(Document entry, String field) {
		return entry.get(field) instanceof String text ? text : null;
	}

	private static IllegalStateException unreadable() {
		return new IllegalStateException(UNREADABLE);
	}

}
