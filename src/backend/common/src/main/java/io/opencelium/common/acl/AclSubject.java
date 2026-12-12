package io.opencelium.common.acl;

import java.util.Objects;

/**
 * The subject of an ACL entry: the OpenCelium users that the entry gives its access level to. An ACL entry is a part
 * of the document of its resource, so the subject names only OpenCelium users of the tenant of that document.
 */
public sealed interface AclSubject {

	/**
	 * 1 OpenCelium user.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	record User(String userId) implements AclSubject {

		public User {
			Objects.requireNonNull(userId, "userId");
		}

	}

	/** Each OpenCelium user of the tenant, also an OpenCelium user that core adds later. */
	record Everyone() implements AclSubject {

	}

}
