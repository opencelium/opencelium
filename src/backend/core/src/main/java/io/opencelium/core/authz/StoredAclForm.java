package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.Optional;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;

/**
 * The names of the stored form of the owner and the ACL entries in the document of a resource with an ACL. The document
 * holds the user ID of the owner in {@value #OWNER} and a list of entries in {@value #ACL}. An entry holds the subject
 * kind in {@value #KIND}, the user ID of an entry for 1 OpenCelium user in {@value #USER_ID}, and the access level in
 * {@value #LEVEL} as the text of {@link #storedLevel}. The access control owns the names and the texts, so that its
 * query condition and the code of each feature that reads or writes the entries use 1 set of them, and a resource of
 * another feature has the same stored form. For a removal in the database, {@link #userEntry} gives the condition that
 * matches the entry for 1 OpenCelium user.
 */
public final class StoredAclForm {

	/** The field of the document of a resource that holds the user ID of its owner. */
	public static final String OWNER = "owner";

	/** The field of the document of a resource that holds its list of ACL entries. */
	public static final String ACL = "acl";

	/** The field of an ACL entry that holds its subject kind. */
	public static final String KIND = "kind";

	/** The field of an ACL entry for 1 OpenCelium user that holds the user ID of that user. */
	public static final String USER_ID = "userId";

	/** The field of an ACL entry that holds its access level. */
	public static final String LEVEL = "level";

	private StoredAclForm() {
	}

	/**
	 * The stored text of an access level: a fixed text in lower case and never the name of a constant, so that a rename
	 * in the access-control model changes no stored entry. The switch has no default branch, so an access level without
	 * a text does not compile.
	 *
	 * @param level an access level
	 * @return the text that a stored entry holds in {@value #LEVEL}
	 */
	public static String storedLevel(AccessLevel level) {
		return switch (level) {
			case VIEW -> "view";
			case EXECUTE -> "execute";
			case EDIT -> "edit";
			case DELETE -> "delete";
			case ADMIN -> "admin";
		};
	}

	/**
	 * @param stored the text of a stored entry in {@value #LEVEL}; can be {@code null}
	 * @return the access level with the text; nothing for a text that no access level has
	 */
	public static Optional<AccessLevel> levelOfStored(String stored) {
		return Arrays.stream(AccessLevel.values()).filter(level -> storedLevel(level).equals(stored)).findFirst();
	}

	/**
	 * The condition of a removal of the stored ACL entry for 1 OpenCelium user: the database applies it to each entry
	 * of the list {@value #ACL}, and an entry with these 2 fields matches whatever its access level is. The entry for
	 * each OpenCelium user and the entries of other OpenCelium users do not match.
	 *
	 * @param userId the ID of the OpenCelium user
	 * @return the fields that the entry must have
	 */
	public static Document userEntry(String userId) {
		return new Document(KIND, SubjectKind.USER.stored()).append(USER_ID, userId);
	}

	/**
	 * The subject kinds of a stored ACL entry, each with its stored text. The text is a fixed text in lower case and
	 * never the name of a constant, so that a rename of a constant changes no stored entry, and a new subject kind
	 * changes no stored entry of another kind.
	 */
	public enum SubjectKind {

		/** An entry for 1 OpenCelium user. */
		USER("user"),

		/** An entry for each OpenCelium user of the tenant. */
		EVERYONE("everyone");

		private final String stored;

		SubjectKind(String stored) {
			this.stored = stored;
		}

		/** @return the text that the stored entry holds in {@value StoredAclForm#KIND} */
		public String stored() {
			return stored;
		}

		/**
		 * @param stored the text of a stored entry in {@value StoredAclForm#KIND}; can be {@code null}
		 * @return the subject kind with the text; nothing for a text that no subject kind has
		 */
		public static Optional<SubjectKind> ofStored(String stored) {
			return Arrays.stream(values()).filter(kind -> kind.stored.equals(stored)).findFirst();
		}

	}

}
