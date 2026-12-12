package io.opencelium.core.invoker.store;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.authz.StoredAclForm.SubjectKind;

import static io.opencelium.core.authz.StoredAclForm.KIND;
import static io.opencelium.core.authz.StoredAclForm.LEVEL;
import static io.opencelium.core.authz.StoredAclForm.USER_ID;

/**
 * The stored form of the owner and the ACL entries of an invoker. The field {@value InvokerDocument#OWNER} holds the ID
 * of the owner. The field {@value InvokerDocument#ACL} is a list, and each entry of it has the subject kind in
 * {@value StoredAclForm#KIND}, the ID of the OpenCelium user in {@value StoredAclForm#USER_ID} for an entry of 1 user,
 * and the access level in {@value StoredAclForm#LEVEL}. The names of the fields and the texts of the subject kinds are
 * those of the access control, which also gives the access rule as a query condition on this form. The access level is
 * kept as a fixed text that this class holds, in lower case, and never as the name of a constant of the access-control
 * model, so that a rename in the model changes no stored entry. The access levels are
 * {@code view}, {@code execute}, {@code edit}, {@code delete} and {@code admin}. The class also builds the stored list
 * for the set or the removal of the entry of 1 OpenCelium user, or of the entry for each OpenCelium user, from the
 * stored list that a read gave: it keeps each other entry exactly as stored, so that the list is equal to the stored
 * list in each field and in its order until another write changes it.
 */
final class AclStorageMapping {

	private static final String UNREADABLE = "A stored ACL entry of an invoker has no known subject kind, no user ID or"
			+ " no known access level.";

	private AclStorageMapping() {
	}

	/**
	 * @return the names of the stored fields that {@link #toRule} reads, for a read that leaves the parts of the
	 *         invoker in the database
	 */
	static String[] fields() {
		return new String[] { InvokerDocument.OWNER, InvokerDocument.ACL };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @return the owner and the ACL entries in their stored order; an invoker without a stored list has no entry
	 * @throws IllegalStateException when a stored entry has no known subject kind, no user ID for a user entry, or no
	 *                               known access level; the text names no stored value
	 */
	static AccessRule toRule(Document fields) {
		return toRule(fields.getString(InvokerDocument.OWNER), storedEntries(fields));
	}

	/**
	 * @param owner   the ID of the owner
	 * @param entries the stored entries, in their stored order
	 * @return the owner and the ACL entries in the order of the list
	 * @throws IllegalStateException when a stored entry is unreadable, as {@link #toRule(Document)} says
	 */
	static AccessRule toRule(String owner, List<Document> entries) {
		return new AccessRule(owner, entries.stream().map(AclStorageMapping::toEntry).toList());
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back
	 * @return the stored entries as the database gave them, in their stored order; empty when the document has no list
	 */
	static List<Document> storedEntries(Document fields) {
		return fields.getList(InvokerDocument.ACL, Document.class, List.of());
	}

	/**
	 * The stored list with the entry of 1 OpenCelium user: the entry of the user keeps its place and gets the access
	 * level, and a user without an entry gets it at the end. A second stored entry of the same user is left out, so that
	 * the list has 1 entry or less for the user. Each other entry stays as it is.
	 *
	 * @param stored the stored entries as a read gave them
	 * @param userId the ID of the OpenCelium user
	 * @param level  the new access level of the entry
	 * @return a new list; the stored list does not change
	 */
	static List<Document> withUserEntry(List<Document> stored, String userId, AccessLevel level) {
		return withEntry(stored, entry -> isEntryOfUser(entry, userId), userEntry(userId, level));
	}

	/**
	 * The stored list with the entry for each OpenCelium user: the entry keeps its place and gets the access level, and
	 * a list without it gets it at the end. A second stored entry for each OpenCelium user is left out, so that the list
	 * has 1 such entry or less. Each other entry stays as it is.
	 *
	 * @param stored the stored entries as a read gave them
	 * @param level  the new access level of the entry
	 * @return a new list; the stored list does not change
	 */
	static List<Document> withEveryoneEntry(List<Document> stored, AccessLevel level) {
		return withEntry(stored, AclStorageMapping::isEntryOfEveryone, everyoneEntry(level));
	}

	/**
	 * @param stored the stored entries as a read gave them
	 * @param userId the ID of the OpenCelium user
	 * @return a new list without the entry of the user; each other entry stays as it is
	 */
	static List<Document> withoutUserEntry(List<Document> stored, String userId) {
		return without(stored, entry -> isEntryOfUser(entry, userId));
	}

	/**
	 * @param stored the stored entries as a read gave them
	 * @return a new list without the entry for each OpenCelium user; each other entry stays as it is
	 */
	static List<Document> withoutEveryoneEntry(List<Document> stored) {
		return without(stored, AclStorageMapping::isEntryOfEveryone);
	}

	/**
	 * The new entry takes the place of the first stored entry of its subject, or the end of the list. Each later stored
	 * entry of the subject is left out.
	 */
	private static List<Document> withEntry(List<Document> stored, Predicate<Document> ofSubject, Document entry) {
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

	private static List<Document> without(List<Document> stored, Predicate<Document> ofSubject) {
		return stored.stream().filter(entry -> !ofSubject.test(entry)).toList();
	}

	private static Document userEntry(String userId, AccessLevel level) {
		return new Document(KIND, SubjectKind.USER.stored()).append(USER_ID, userId).append(LEVEL, storedText(level));
	}

	private static Document everyoneEntry(AccessLevel level) {
		return new Document(KIND, SubjectKind.EVERYONE.stored()).append(LEVEL, storedText(level));
	}

	private static boolean isEntryOfUser(Document entry, String userId) {
		return SubjectKind.USER.stored().equals(entry.getString(KIND)) && userId.equals(entry.getString(USER_ID));
	}

	private static boolean isEntryOfEveryone(Document entry) {
		return SubjectKind.EVERYONE.stored().equals(entry.getString(KIND));
	}

	private static AclEntry toEntry(Document entry) {
		SubjectKind kind = SubjectKind.ofStored(entry.getString(KIND)).orElseThrow(AclStorageMapping::unreadable);
		AclSubject subject = switch (kind) {
			case USER -> new AclSubject.User(userId(entry));
			case EVERYONE -> new AclSubject.Everyone();
		};
		return new AclEntry(subject, level(entry.getString(LEVEL)));
	}

	private static String userId(Document entry) {
		String userId = entry.getString(USER_ID);
		if (userId == null) {
			throw unreadable();
		}
		return userId;
	}

	private static AccessLevel level(String stored) {
		return Arrays.stream(AccessLevel.values()).filter(level -> storedText(level).equals(stored)).findFirst()
			.orElseThrow(AclStorageMapping::unreadable);
	}

	/**
	 * The stored text of an access level. The switch has no default branch, so an access level without a text does not
	 * compile.
	 */
	private static String storedText(AccessLevel level) {
		return switch (level) {
			case VIEW -> "view";
			case EXECUTE -> "execute";
			case EDIT -> "edit";
			case DELETE -> "delete";
			case ADMIN -> "admin";
		};
	}

	private static IllegalStateException unreadable() {
		return new IllegalStateException(UNREADABLE);
	}

}
