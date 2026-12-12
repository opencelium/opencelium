package io.opencelium.common.acl;

import java.util.Objects;

/**
 * An ACL entry of a resource: it gives 1 access level on the resource to its subject.
 *
 * @param subject the OpenCelium users that the entry gives the access level to
 * @param level   the access level of the entry
 */
public record AclEntry(AclSubject subject, AccessLevel level) {

	public AclEntry {
		Objects.requireNonNull(subject, "subject");
		Objects.requireNonNull(level, "level");
	}

}
