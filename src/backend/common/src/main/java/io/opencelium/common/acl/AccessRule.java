package io.opencelium.common.acl;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record AccessRule(String owner, List<AclEntry> entries) {

	public AccessRule {
		Objects.requireNonNull(owner, "owner");
		entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
	}

	/**
	 * Does not know the rule "tenant admin", so a feature of core asks {@code ResourceAccess}, or {@code RunOwner} for
	 * a run. The user must be one of the tenant of the resource, because an ACL entry for everyone matches each user
	 * ID.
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
