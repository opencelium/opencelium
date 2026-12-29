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

/**
 * The mapping between the stored form of {@link StoredAclForm} and the access rule, the same for each resource with an
 * ACL.
 * <p>
 * An entry that the class cannot read is an error and never an entry that gives nothing: an ignored entry would change
 * who has access. A new list keeps each other entry exactly as stored, in each field and in the order, because a
 * conditional replace compares the stored lists.
 */
public final class StoredAclMapping {

	private static final String UNREADABLE = "A stored ACL entry has no known subject kind, no user ID or no known"
			+ " access level.";

	private StoredAclMapping() {
	}

	/** For a read that leaves the other fields of the resource in the database. */
	public static String[] fields() {
		return new String[] { OWNER, ACL };
	}

	/**
	 * @param fields has the fields of {@link #fields()}; a resource without a stored list has no entry
	 * @throws IllegalStateException when a stored entry is unreadable, as {@link #toRule(String, List)} says
	 */
	public static AccessRule toRule(Document fields) {
		return toRule(fields.getString(OWNER), storedEntries(fields));
	}

	/**
	 * @throws IllegalStateException when a stored entry has no known subject kind, no user ID for a user entry, or no
	 *                               known access level; the text names no stored value
	 */
	public static AccessRule toRule(String owner, List<Document> entries) {
		return new AccessRule(owner, entries.stream().map(StoredAclMapping::toEntry).toList());
	}

	/** @return the entries in their stored order; empty when the document has no list */
	public static List<Document> storedEntries(Document fields) {
		return fields.getList(ACL, Document.class, List.of());
	}

	/**
	 * The entry of the subject keeps its place, and a subject without an entry gets it at the end. A second stored
	 * entry of the same subject is left out.
	 */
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

	/** The entries of single OpenCelium users stay when the subject is each OpenCelium user. */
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

	/** @return {@code null} when the entry has no such field or the field is no text */
	private static String text(Document entry, String field) {
		return entry.get(field) instanceof String text ? text : null;
	}

	private static IllegalStateException unreadable() {
		return new IllegalStateException(UNREADABLE);
	}

}
