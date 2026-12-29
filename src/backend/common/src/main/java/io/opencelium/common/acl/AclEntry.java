package io.opencelium.common.acl;

import java.util.Objects;

/** An ACL entry of a resource: it gives 1 access level on the resource to its subject. */
public record AclEntry(AclSubject subject, AccessLevel level) {

	public AclEntry {
		Objects.requireNonNull(subject, "subject");
		Objects.requireNonNull(level, "level");
	}

}
