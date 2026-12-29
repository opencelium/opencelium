package io.opencelium.common.acl;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The access rule of 1 resource: its owner and its ACL entries. The owner has {@link AccessLevel#ADMIN}, and no ACL
 * entry changes this. An ACL entry gives its access level to its subject. The highest of these access levels applies.
 * Without an access level, the OpenCelium user has no access, and the resource does not exist for that user.
 *
 * @param entries the ACL entries of the resource; empty while only the owner has access
 */
public record AccessRule(String owner, List<AclEntry> entries) {

	public AccessRule {
		Objects.requireNonNull(owner, "owner");
		entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
	}

	/**
	 * @param userId an OpenCelium user of the tenant of the resource. The caller must make sure of it, because an entry
	 *               for everyone matches each ID.
	 * @return the highest access level that the owner and the ACL entries give to the OpenCelium user; nothing when
	 *         the OpenCelium user is not the owner and no ACL entry names that user or each OpenCelium user
	 */
	public Optional<AccessLevel> levelOf(String userId) {
		Objects.requireNonNull(userId, "userId");
		if (owner.equals(userId)) {
			return Optional.of(AccessLevel.ADMIN);
		}
		return entries.stream()
			.filter(entry -> gives(entry.subject(), userId))
			.map(AclEntry::level)
			.max(Comparator.naturalOrder());
	}

	private static boolean gives(AclSubject subject, String userId) {
		return switch (subject) {
			case AclSubject.User user -> user.userId().equals(userId);
			case AclSubject.Everyone _ -> true;
		};
	}

}
