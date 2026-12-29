package io.opencelium.common.acl;

import java.util.Objects;

public sealed interface AclSubject {

	record User(String userId) implements AclSubject {

		public User {
			Objects.requireNonNull(userId, "userId");
		}

	}

	record Everyone() implements AclSubject {

	}

}
