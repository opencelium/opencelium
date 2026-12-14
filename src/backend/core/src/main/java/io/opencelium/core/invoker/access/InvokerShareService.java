package io.opencelium.core.invoker.access;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.config.TerminalText;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.store.AclChangeResult;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.user.UserIdMatch;
import io.opencelium.core.user.UsernameLookup;

/**
 * The set, the change and the removal of the ACL entry of 1 OpenCelium user of an invoker, or of the ACL entry for each
 * OpenCelium user of the tenant, for an OpenCelium user with the access level {@code admin}. The request is examined in
 * this order, and the first failure is the result:
 * <ol>
 * <li>The invoker key and the access level of the sender. An invoker key that no invoker of the tenant has and an invoker
 * without an access level give the same result, and an access level below {@code admin} is refused. The service reads
 * no byte of the body before this step is over, so a sender without access learns nothing from the answer to its
 * body.</li>
 * <li>The form of the body, which also limits the access level for each OpenCelium user to {@code delete}.</li>
 * <li>The OpenCelium user of the body, by its username or its email: an unknown text and a text that names 2
 * OpenCelium users give their own errors. A request for each OpenCelium user of the tenant has no such user and skips
 * this step and the next one.</li>
 * <li>The owner: no ACL entry names the owner, also not for the level {@code none}.</li>
 * </ol>
 * The invoker service then writes the entry. The result holds the owner and the ACL entries after the write, with
 * current usernames and with no user ID. Each write that changes an entry writes 1 line at the level INFO: the invoker
 * key, the new access level or {@code none}, the username of the sender and the username of the entry, or the word
 * {@code everyone} for the entry for each OpenCelium user. The line has no user ID, and it has no email unless the
 * email is the username. A request that changes nothing writes no line.
 */
@Service
class InvokerShareService {

	private static final Log log = LogFactory.getLog(InvokerShareService.class);

	/** In the log line for an OpenCelium user that the tenant has no longer, for example deleted since the request. */
	private static final String GONE_USERNAME = "(no longer a user)";

	private final InvokerService invokers;

	private final UsernameLookup users;

	private final InvokerAccessService access;

	InvokerShareService(InvokerService invokers, UsernameLookup users, InvokerAccessService access) {
		this.invokers = invokers;
		this.users = users;
		this.access = access;
	}

	/**
	 * @param sender the OpenCelium user who sets, changes or removes the entry
	 * @param key    the invoker key
	 * @param body   the body of the request, read only when the sender has the access level {@code admin}
	 * @return the owner and the ACL entries after the request, or the error of the request
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@code admin}
	 * @throws IOException                   when the stream of the body cannot be read
	 */
	ShareResult share(UserPrincipal sender, String key, InputStream body) throws IOException {
		Optional<AccessRule> rule = invokers.readAccess(sender, key);
		if (rule.isEmpty()) {
			return new ShareResult.Refused(InvokerError.INVOKER_NOT_FOUND);
		}
		Optional<AccessRequest> request = AccessRequest.read(body);
		if (request.isEmpty()) {
			return new ShareResult.Refused(InvokerError.INVALID_ACCESS_REQUEST);
		}
		return request.get().everyone() ? write(sender, key, new AclSubject.Everyone(), request.get().level())
				: shareWithUser(sender, key, rule.get().owner(), request.get());
	}

	private ShareResult shareWithUser(UserPrincipal sender, String key, String ownerId, AccessRequest request) {
		return switch (users.userIdOf(request.user())) {
			case UserIdMatch.Unknown _ -> new ShareResult.Refused(InvokerError.UNKNOWN_USER);
			case UserIdMatch.Ambiguous _ -> new ShareResult.Refused(InvokerError.AMBIGUOUS_USER);
			case UserIdMatch.Found found -> found.userId().equals(ownerId)
					? new ShareResult.Refused(InvokerError.OWNER_ACCESS_ENTRY)
					: write(sender, key, new AclSubject.User(found.userId()), request.level());
		};
	}

	private ShareResult write(UserPrincipal sender, String key, AclSubject subject, Optional<AccessLevel> level) {
		AclChangeResult result = level.isPresent() ? set(sender, key, subject, level.get())
				: remove(sender, key, subject);
		return switch (result) {
			case AclChangeResult.NotFound _ -> new ShareResult.Refused(InvokerError.INVOKER_NOT_FOUND);
			case AclChangeResult.Unchanged unchanged -> new ShareResult.Shared(access.view(unchanged.rule()));
			case AclChangeResult.Changed changed -> {
				logChange(sender, key, subject, level);
				yield new ShareResult.Shared(access.view(changed.rule()));
			}
		};
	}

	private AclChangeResult set(UserPrincipal sender, String key, AclSubject subject, AccessLevel level) {
		return switch (subject) {
			case AclSubject.User user -> invokers.setUserEntry(sender, key, user.userId(), level);
			case AclSubject.Everyone _ -> invokers.setEveryoneEntry(sender, key, level);
		};
	}

	private AclChangeResult remove(UserPrincipal sender, String key, AclSubject subject) {
		return switch (subject) {
			case AclSubject.User user -> invokers.removeUserEntry(sender, key, user.userId());
			case AclSubject.Everyone _ -> invokers.removeEveryoneEntry(sender, key);
		};
	}

	/**
	 * The usernames are the current ones. They come from the tenant and can come from an IdP or a directory, so a
	 * control character in a username must not break the line or forge another one. The entry for each OpenCelium user
	 * is named {@code everyone} and holds no username.
	 */
	private void logChange(UserPrincipal sender, String key, AclSubject subject, Optional<AccessLevel> level) {
		Set<String> userIds = new HashSet<>();
		userIds.add(sender.userId());
		if (subject instanceof AclSubject.User user) {
			userIds.add(user.userId());
		}
		Map<String, String> usernames = users.usernamesOf(userIds);
		log.info("The access to the invoker " + key + " changed to " + levelText(level) + ": the OpenCelium user "
				+ printable(usernames, sender.userId()) + " changed the ACL entry " + entryText(subject, usernames)
				+ ".");
	}

	private static String entryText(AclSubject subject, Map<String, String> usernames) {
		return switch (subject) {
			case AclSubject.User user -> "of the OpenCelium user " + printable(usernames, user.userId());
			case AclSubject.Everyone _ -> "for everyone";
		};
	}

	private static String levelText(Optional<AccessLevel> level) {
		return level.map(each -> each.name().toLowerCase(Locale.ROOT)).orElse("none");
	}

	private static String printable(Map<String, String> usernames, String userId) {
		return TerminalText.printable(usernames.getOrDefault(userId, GONE_USERNAME));
	}

}
