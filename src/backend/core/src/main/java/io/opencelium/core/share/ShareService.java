package io.opencelium.core.share;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.bson.Document;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.config.TerminalText;
import io.opencelium.core.user.UserIdMatch;
import io.opencelium.core.user.UsernameLookup;

/**
 * The read of the owner and the ACL entries of a resource, and the set, the change and the removal of the ACL entry of
 * 1 OpenCelium user or of the ACL entry for each OpenCelium user of the tenant, for an OpenCelium user with the access
 * level {@code admin}. The caller names the resource with the {@link SharedResource} of its feature.
 * <p>
 * The read gives the current usernames of the owner and of the OpenCelium users of the entries, read with 1 query, so
 * that no user ID reaches the response. An entry for an OpenCelium user that the current tenant has no longer is left
 * out, because the entry shows only a username and has none to show. A sender that was deleted after its login gets the
 * answer to a request without a valid token, as for a share.
 * <p>
 * A share examines the request in this order, and the first failure is the result:
 * <ol>
 * <li>The sender. A sender that was deleted after its login gets the answer to a request without a valid token, the
 * same for each key, so the answer does not show whether a resource has the key.</li>
 * <li>The key and the access level of the sender. A key that no resource of the tenant has and a resource without an
 * access level give the same result, and an access level below {@code admin} is refused. The service reads no byte of
 * the body before this step is over, so a sender without access learns nothing from the answer to its body.</li>
 * <li>The form of the body, with the access levels that the resource accepts and the access level {@code delete} or
 * lower for each OpenCelium user.</li>
 * <li>The OpenCelium user of the body, by its username or its email: an unknown text and a text that names 2
 * OpenCelium users give their own errors. A request for each OpenCelium user of the tenant has no such user and skips
 * this step and the next one.</li>
 * <li>The owner: no ACL entry names the owner, also not for the level {@code none}.</li>
 * </ol>
 * The write then runs in rounds. Each round reads the owner and the stored entries, examines the access level
 * {@code admin} of the sender, builds the new list from the stored one, and gives it to the conditional replace of the
 * resource, which matches only while the stored list is still the list of the read and the sender still has
 * {@code admin}. The database changes 1 document atomically, so of 2 writes that read the same list only 1 matches, and
 * no transaction is necessary. A write that matches nothing lost a race: the next round reads the list and examines
 * the access again, up to {@value #MAX_ENTRY_TRIES} tries. An entry that is as the request wants it already is no
 * write.
 * <p>
 * The result holds the owner and the ACL entries after the write, with current usernames and with no user ID. Each
 * write that changes an entry writes 1 line at the level INFO: the word of the resource and its key, the new access
 * level or {@code none}, the username of the sender and the username of the entry, or the word {@code everyone} for the
 * entry for each OpenCelium user. The line has no user ID, and it has no email unless the email is the username. A
 * request that changes nothing writes no line.
 */
@Service
public final class ShareService {

	private static final Log log = LogFactory.getLog(ShareService.class);

	/**
	 * The tries of the set or the removal of 1 ACL entry: each round in which another write of the list came between the
	 * read and the update counts. A round loses only to a write that changed the list, so the bound is far above the
	 * number of writers that meet in practice.
	 */
	private static final int MAX_ENTRY_TRIES = 10;

	/** In the log line for an OpenCelium user that the tenant has no longer, for example deleted since the request. */
	private static final String GONE_USERNAME = "(no longer a user)";

	private final UsernameLookup users;

	private final ResourceAccess access;

	ShareService(UsernameLookup users, ResourceAccess access) {
		this.users = users;
		this.access = access;
	}

	/**
	 * @param resource the resources of the feature of the key
	 * @param sender   the OpenCelium user who reads
	 * @param key      the key of the resource
	 * @return the owner and the entries with usernames; nothing when no resource has the key and when the sender has no
	 *         access to the resource
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@code admin}
	 * @throws org.springframework.security.core.AuthenticationException when the sender was deleted after its login, the
	 *                                       same for each key, as {@link ResourceAccess#requireStoredSender} says
	 */
	public Optional<AccessView> read(SharedResource resource, UserPrincipal sender, String key) {
		access.requireStoredSender(sender.userId());
		return resource.readAcl(sender, key).map(stored -> view(stored.rule()));
	}

	/**
	 * @param resource the resources of the feature of the key
	 * @param sender   the OpenCelium user who sets, changes or removes the entry
	 * @param key      the key of the resource
	 * @param body     the body of the request, read only when the sender has the access level {@code admin}
	 * @return the owner and the ACL entries after the request, the error of the request, or
	 *         {@link ShareResult.NotFound} for a key that no resource with an access level of the sender has
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@code admin}
	 * @throws org.springframework.security.core.AuthenticationException when the sender was deleted after its login, the
	 *                                       same for each key, as {@link ResourceAccess#requireStoredSender} says
	 * @throws IOException                   when the stream of the body cannot be read
	 * @throws IllegalStateException         when {@value #MAX_ENTRY_TRIES} tries each met another write of the list
	 */
	public ShareResult share(SharedResource resource, UserPrincipal sender, String key, InputStream body)
			throws IOException {
		access.requireStoredSender(sender.userId());
		Optional<StoredAcl> stored = resource.readAcl(sender, key);
		if (stored.isEmpty()) {
			return new ShareResult.NotFound();
		}
		Optional<AccessRequest> request = AccessRequest.read(body, resource.levels());
		if (request.isEmpty()) {
			return new ShareResult.Refused(ShareError.INVALID_ACCESS_REQUEST);
		}
		if (request.get().everyone()) {
			return write(resource, sender, key, new AclSubject.Everyone(), request.get().level());
		}
		return switch (users.userIdOf(request.get().user())) {
			case UserIdMatch.Unknown _ -> new ShareResult.Refused(ShareError.UNKNOWN_USER);
			case UserIdMatch.Ambiguous _ -> new ShareResult.Refused(ShareError.AMBIGUOUS_USER);
			case UserIdMatch.Found found -> found.userId().equals(stored.get().rule().owner())
					? new ShareResult.Refused(ShareError.OWNER_ACCESS_ENTRY)
					: write(resource, sender, key, new AclSubject.User(found.userId()), request.get().level());
		};
	}

	/**
	 * The rounds of a change of the ACL entries, as the class says.
	 *
	 * @param level the new access level of the entry of the subject; empty to remove the entry
	 */
	private ShareResult write(SharedResource resource, UserPrincipal sender, String key, AclSubject subject,
			Optional<AccessLevel> level) {
		for (int attempt = 1; attempt <= MAX_ENTRY_TRIES; attempt++) {
			Optional<StoredAcl> stored = resource.readAcl(sender, key);
			if (stored.isEmpty()) {
				return new ShareResult.NotFound();
			}
			AccessRule rule = stored.get().rule();
			if (isDone(rule, subject, level)) {
				return new ShareResult.Shared(view(rule));
			}
			List<Document> changed = level.isPresent()
					? StoredAclMapping.withEntry(stored.get().entries(), subject, level.get())
					: StoredAclMapping.withoutEntry(stored.get().entries(), subject);
			if (resource.replaceAcl(sender, key, stored.get().entries(), changed)) {
				logChange(resource, sender, key, subject, level);
				return new ShareResult.Shared(view(StoredAclMapping.toRule(rule.owner(), changed)));
			}
		}
		throw new IllegalStateException("The ACL entries of a resource changed in each of " + MAX_ENTRY_TRIES
				+ " tries.");
	}

	/** @return {@code true} when the entry of the subject has the access level, or has no entry for a removal */
	private static boolean isDone(AccessRule rule, AclSubject subject, Optional<AccessLevel> level) {
		if (level.isPresent()) {
			return rule.entries().contains(new AclEntry(subject, level.get()));
		}
		return rule.entries().stream().noneMatch(entry -> subject.equals(entry.subject()));
	}

	/**
	 * @param rule the owner and the ACL entries of a resource
	 * @return the owner and the entries with the current usernames, read in 1 query
	 */
	private AccessView view(AccessRule rule) {
		Set<String> userIds = new HashSet<>();
		userIds.add(rule.owner());
		for (AclEntry entry : rule.entries()) {
			if (entry.subject() instanceof AclSubject.User user) {
				userIds.add(user.userId());
			}
		}
		Map<String, String> usernames = users.usernamesOf(userIds);
		List<AccessView.Entry> entries = rule.entries()
			.stream()
			.flatMap(entry -> shown(entry, usernames).stream())
			.toList();
		return new AccessView(usernames.get(rule.owner()), entries);
	}

	private static Optional<AccessView.Entry> shown(AclEntry entry, Map<String, String> usernames) {
		return switch (entry.subject()) {
			case AclSubject.User user -> Optional.ofNullable(usernames.get(user.userId()))
				.map(username -> AccessView.Entry.ofUser(username, entry.level()));
			case AclSubject.Everyone _ -> Optional.of(AccessView.Entry.ofEveryone(entry.level()));
		};
	}

	/**
	 * The usernames are the current ones. They come from the tenant and can come from an IdP or a directory, so a
	 * control character in a username must not break the line or forge another one. The entry for each OpenCelium user
	 * is named {@code everyone} and holds no username.
	 */
	private void logChange(SharedResource resource, UserPrincipal sender, String key, AclSubject subject,
			Optional<AccessLevel> level) {
		Set<String> userIds = new HashSet<>();
		userIds.add(sender.userId());
		if (subject instanceof AclSubject.User user) {
			userIds.add(user.userId());
		}
		Map<String, String> usernames = users.usernamesOf(userIds);
		log.info("The access to the " + resource.noun() + " " + key + " changed to " + levelText(level)
				+ ": the OpenCelium user " + printable(usernames, sender.userId()) + " changed the ACL entry "
				+ entryText(subject, usernames) + ".");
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
