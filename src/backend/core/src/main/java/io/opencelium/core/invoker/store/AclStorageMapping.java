package io.opencelium.core.invoker.store;

import java.util.Arrays;
import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;

/**
 * The stored form of the owner and the ACL entries of an invoker. The field {@value InvokerDocument#OWNER} holds the ID
 * of the owner. The field {@value InvokerDocument#ACL} is a list, and each entry of it has the subject kind in
 * {@value #KIND}, the ID of the OpenCelium user in {@value #USER_ID} for an entry of 1 user, and the access level in
 * {@value #LEVEL}. The subject kind and the access level are kept as fixed texts that this class holds, in lower case,
 * and never as the name of a class or of a constant of the access-control model, so that a rename in the model changes
 * no stored entry, and a new subject kind changes no stored entry of another kind. The access levels are
 * {@code view}, {@code execute}, {@code edit}, {@code delete} and {@code admin}.
 */
final class AclStorageMapping {

	private static final String KIND = "kind";

	private static final String USER_ID = "userId";

	private static final String LEVEL = "level";

	private static final String UNREADABLE = "A stored ACL entry of an invoker has no known subject kind, no user ID or"
			+ " no known access level.";

	/** The subject kinds of a stored entry, each with its text. */
	private enum Kind {

		USER("user"), EVERYONE("everyone");

		private final String stored;

		Kind(String stored) {
			this.stored = stored;
		}

		static Kind ofStored(String stored) {
			return Arrays.stream(values()).filter(kind -> kind.stored.equals(stored)).findFirst()
				.orElseThrow(AclStorageMapping::unreadable);
		}

	}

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
		List<Document> stored = fields.getList(InvokerDocument.ACL, Document.class, List.of());
		return new AccessRule(fields.getString(InvokerDocument.OWNER),
				stored.stream().map(AclStorageMapping::toEntry).toList());
	}

	private static AclEntry toEntry(Document entry) {
		AclSubject subject = switch (Kind.ofStored(entry.getString(KIND))) {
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
