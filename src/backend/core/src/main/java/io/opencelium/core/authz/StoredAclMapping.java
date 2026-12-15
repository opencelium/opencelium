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
 * The mapping between the stored form of the owner and the ACL entries of a resource, with the names of
 * {@link StoredAclForm}, and the access rule. Each resource with an ACL has this 1 stored form, so each feature reads
 * and builds its stored list with this class.
 * <p>
 * The read gives the owner and the entries in their stored order. An entry that the class cannot read is an error and
 * never an entry that gives nothing: an ignored entry would change who has access. The build of a new list for the set
 * or the removal of the entry of 1 subject keeps each other entry exactly as stored, so that the list is equal to the
 * stored list in each field and in its order until another write changes it, and a conditional replace can compare the
 * 2 lists.
 */
public final class StoredAclMapping {

	private static final String UNREADABLE = "A stored ACL entry has no known subject kind, no user ID or no known"
			+ " access level.";

	private StoredAclMapping() {
	}

	/**
	 * @return the names of the stored fields that {@link #toRule(Document)} and {@link #storedEntries} read, for a read
	 *         that leaves the other fields of the resource in the database
	 */
	public static String[] fields() {
		return new String[] { OWNER, ACL };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @return the owner and the ACL entries in their stored order; a resource without a stored list has no entry
	 * @throws IllegalStateException when a stored entry is unreadable, as {@link #toRule(String, List)} says
	 */
	public static AccessRule toRule(Document fields) {
		return toRule(fields.getString(OWNER), storedEntries(fields));
	}

	/**
	 * @param owner   the ID of the owner
	 * @param entries the stored entries, in their stored order
	 * @return the owner and the ACL entries in the order of the list
	 * @throws IllegalStateException when a stored entry has no known subject kind, no user ID for a user entry, or no
	 *                               known access level; the text names no stored value
	 */
	public static AccessRule toRule(String owner, List<Document> entries) {
		return new AccessRule(owner, entries.stream().map(StoredAclMapping::toEntry).toList());
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @return the stored entries as the database gave them, in their stored order; empty when the document has no list
	 */
	public static List<Document> storedEntries(Document fields) {
		return fields.getList(ACL, Document.class, List.of());
	}

	/**
	 * The stored list with the entry of the subject: the entry of the subject keeps its place and gets the access
	 * level, and a subject without an entry gets it at the end. A second stored entry of the same subject is left out,
	 * so that the list has 1 entry or less for the subject. Each other entry stays as it is.
	 *
	 * @param stored  the stored entries as a read gave them
	 * @param subject 1 OpenCelium user, or each OpenCelium user of the tenant
	 * @param level   the new access level of the entry
	 * @return a new list; the stored list does not change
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

	/**
	 * @param stored  the stored entries as a read gave them
	 * @param subject 1 OpenCelium user, or each OpenCelium user of the tenant
	 * @return a new list without the entry of the subject; each other entry stays as it is, also the entries of single
	 *         OpenCelium users when the subject is each OpenCelium user
	 */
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

	/** @return the text of the field; {@code null} when the entry has no such field or the field is no text */
	private static String text(Document entry, String field) {
		return entry.get(field) instanceof String text ? text : null;
	}

	private static IllegalStateException unreadable() {
		return new IllegalStateException(UNREADABLE);
	}

}
