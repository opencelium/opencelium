package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.Optional;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;

/**
 * The names and the texts of the stored form of the owner and the ACL entries. The access control owns them, so that
 * its query condition and the code of each feature that reads or writes the entries use 1 set of them.
 */
public final class StoredAclForm {

	/** The user ID of the owner. */
	public static final String OWNER = "owner";

	public static final String ACL = "acl";

	public static final String KIND = "kind";

	/** Only in an entry for 1 OpenCelium user. */
	public static final String USER_ID = "userId";

	public static final String LEVEL = "level";

	private StoredAclForm() {
	}

	/**
	 * The text is fixed and never the name of a constant, so that a rename in the access-control model changes no
	 * stored entry. The switch has no default branch, so an access level without a text does not compile.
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

	/** @return empty for {@code null} and for a text that no access level has */
	public static Optional<AccessLevel> levelOfStored(String stored) {
		return Arrays.stream(AccessLevel.values()).filter(level -> storedLevel(level).equals(stored)).findFirst();
	}

	/**
	 * The condition of a removal of the stored ACL entry for 1 OpenCelium user. An entry with these 2 fields matches
	 * whatever its access level is.
	 */
	public static Document userEntry(String userId) {
		return new Document(KIND, SubjectKind.USER.stored()).append(USER_ID, userId);
	}

	/**
	 * The stored text is fixed and never the name of a constant, so that a rename of a constant changes no stored
	 * entry.
	 */
	public enum SubjectKind {

		USER("user"),

		EVERYONE("everyone");

		private final String stored;

		SubjectKind(String stored) {
			this.stored = stored;
		}

		public String stored() {
			return stored;
		}

		/** @return empty for {@code null} and for a text that no subject kind has */
		public static Optional<SubjectKind> ofStored(String stored) {
			return Arrays.stream(values()).filter(kind -> kind.stored.equals(stored)).findFirst();
		}

	}

}
