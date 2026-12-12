package io.opencelium.core.invoker.access;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.user.UsernameLookup;

/**
 * The owner and the ACL entries of an invoker for an OpenCelium user with the access level {@code admin}. The invoker
 * service checks the access level. This service then reads the current usernames of the owner and of the OpenCelium
 * users of the entries with 1 query, so that no user ID reaches the response. An entry for an OpenCelium user that the
 * current tenant has no longer is left out, because the entry shows only a username and has none to show.
 */
@Service
class InvokerAccessService {

	private final InvokerService invokers;

	private final UsernameLookup users;

	InvokerAccessService(InvokerService invokers, UsernameLookup users) {
		this.invokers = invokers;
		this.users = users;
	}

	/**
	 * @param sender the OpenCelium user who reads
	 * @param key    the invoker key
	 * @return the owner and the entries with usernames; nothing when no invoker has the key and when the sender has no
	 *         access to the invoker
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@code admin}
	 */
	Optional<AccessView> read(UserPrincipal sender, String key) {
		return invokers.readAccess(sender, key).map(this::view);
	}

	/**
	 * @param rule the owner and the ACL entries of an invoker
	 * @return the owner and the entries with the current usernames, read in 1 query
	 */
	AccessView view(AccessRule rule) {
		Map<String, String> usernames = users.usernamesOf(userIdsOf(rule));
		List<AccessView.Entry> entries = rule.entries()
			.stream()
			.flatMap(entry -> shown(entry, usernames).stream())
			.toList();
		return new AccessView(usernames.get(rule.owner()), entries);
	}

	/** The owner and each OpenCelium user of an entry, each 1 time. */
	private static Set<String> userIdsOf(AccessRule rule) {
		Set<String> userIds = new HashSet<>();
		userIds.add(rule.owner());
		for (AclEntry entry : rule.entries()) {
			if (entry.subject() instanceof AclSubject.User user) {
				userIds.add(user.userId());
			}
		}
		return userIds;
	}

	private static Optional<AccessView.Entry> shown(AclEntry entry, Map<String, String> usernames) {
		return switch (entry.subject()) {
			case AclSubject.User user -> Optional.ofNullable(usernames.get(user.userId()))
				.map(username -> AccessView.Entry.ofUser(username, entry.level()));
			case AclSubject.Everyone _ -> Optional.of(AccessView.Entry.ofEveryone(entry.level()));
		};
	}

}
