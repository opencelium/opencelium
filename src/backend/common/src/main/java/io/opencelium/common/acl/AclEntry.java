package io.opencelium.common.acl;

import java.util.Objects;

public record AclEntry(AclSubject subject, AccessLevel level) {

	public AclEntry {
		Objects.requireNonNull(subject, "subject");
		Objects.requireNonNull(level, "level");
	}

}
