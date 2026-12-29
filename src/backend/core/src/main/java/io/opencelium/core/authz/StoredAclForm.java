package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.Optional;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;

public final class StoredAclForm {

	public static final String OWNER = "owner";

	public static final String ACL = "acl";

	public static final String KIND = "kind";

	public static final String USER_ID = "userId";

	public static final String LEVEL = "level";

	private StoredAclForm() {
	}

	/** A fixed text and never the name of a constant: a rename must not change the stored entries. */
	public static String storedLevel(AccessLevel level) {
		return switch (level) {
			case VIEW -> "view";
			case EXECUTE -> "execute";
			case EDIT -> "edit";
			case DELETE -> "delete";
			case ADMIN -> "admin";
		};
	}

	public static Optional<AccessLevel> levelOfStored(String stored) {
		return Arrays.stream(AccessLevel.values()).filter(level -> storedLevel(level).equals(stored)).findFirst();
	}

	public static Document userEntry(String userId) {
		return new Document(KIND, SubjectKind.USER.stored()).append(USER_ID, userId);
	}

	/** A fixed text and never the name of a constant: a rename must not change the stored entries. */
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

		public static Optional<SubjectKind> ofStored(String stored) {
			return Arrays.stream(values()).filter(kind -> kind.stored.equals(stored)).findFirst();
		}

	}

}
