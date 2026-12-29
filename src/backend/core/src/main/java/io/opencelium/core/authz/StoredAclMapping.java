package io.opencelium.core.authz;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.authz.StoredAclForm.SubjectKind;

import static io.opencelium.core.authz.StoredAclForm.ACL;
import static io.opencelium.core.authz.StoredAclForm.KIND;
import static io.opencelium.core.authz.StoredAclForm.LEVEL;
import static io.opencelium.core.authz.StoredAclForm.OWNER;
import static io.opencelium.core.authz.StoredAclForm.USER_ID;

public final class StoredAclMapping {

	private static final String UNREADABLE = "A stored ACL entry has no known subject kind, no user ID or no known"
			+ " access level.";

	private StoredAclMapping() {
	}

	public static String[] fields() {
		return new String[] { OWNER, ACL };
	}

	public static AccessRule toRule(Document fields) {
		return toRule(fields.getString(OWNER), storedEntries(fields));
	}

	/** An entry that cannot be read is an error: an ignored entry would change who has access. */
	public static AccessRule toRule(String owner, List<Document> entries) {
		return new AccessRule(owner, entries.stream().map(StoredAclMapping::toEntry).toList());
	}

	public static List<Document> storedEntries(Document fields) {
		return fields.getList(ACL, Document.class, List.of());
	}

	/** Each other entry stays exactly as stored, because a conditional replace compares the lists. */
	public static List<Document> withEntry(List<Document> stored, AclSubject subject, AccessLevel level) {
		Predicate<Document> ofSubject = ofSubject(subject);
		Document entry = storedEntry(subject, level);
		List<Document> entries = new ArrayList<>(stored.size() + 1);
		boolean placed = false;
		for (Document each : stored) {
			if (!ofSubject.test(each)) {
				entries.add(each);
			}
			else if (!placed) {
				entries.add(entry);
				placed = true;
			}
		}
		if (!placed) {
			entries.add(entry);
		}
		return entries;
	}

	public static List<Document> withoutEntry(List<Document> stored, AclSubject subject) {
		return stored.stream().filter(ofSubject(subject).negate()).toList();
	}

	private static Document storedEntry(AclSubject subject, AccessLevel level) {
		return switch (subject) {
			case AclSubject.User user -> new Document(KIND, SubjectKind.USER.stored()).append(USER_ID, user.userId())
				.append(LEVEL, StoredAclForm.storedLevel(level));
			case AclSubject.Everyone _ -> new Document(KIND, SubjectKind.EVERYONE.stored()).append(LEVEL,
					StoredAclForm.storedLevel(level));
		};
	}

	private static Predicate<Document> ofSubject(AclSubject subject) {
		return switch (subject) {
			case AclSubject.User user -> entry -> SubjectKind.USER.stored().equals(text(entry, KIND))
					&& user.userId().equals(text(entry, USER_ID));
			case AclSubject.Everyone _ -> entry -> SubjectKind.EVERYONE.stored().equals(text(entry, KIND));
		};
	}

	private static AclEntry toEntry(Document entry) {
		SubjectKind kind = SubjectKind.ofStored(text(entry, KIND)).orElseThrow(StoredAclMapping::unreadable);
		AclSubject subject = switch (kind) {
			case USER -> new AclSubject.User(userId(entry));
			case EVERYONE -> new AclSubject.Everyone();
		};
		AccessLevel level = StoredAclForm.levelOfStored(text(entry, LEVEL)).orElseThrow(StoredAclMapping::unreadable);
		return new AclEntry(subject, level);
	}

	private static String userId(Document entry) {
		String userId = text(entry, USER_ID);
		if (userId == null) {
			throw unreadable();
		}
		return userId;
	}

	private static String text(Document entry, String field) {
		return entry.get(field) instanceof String text ? text : null;
	}

	private static IllegalStateException unreadable() {
		return new IllegalStateException(UNREADABLE);
	}

}
