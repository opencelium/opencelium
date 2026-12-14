package io.opencelium.core.user;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Finds or creates the user of an LDAP login in the current tenant. It refuses a locked user, and a new user whose
 * username or email belongs to another user. Each operation stops with {@link NoCurrentTenantException} without a
 * current tenant.
 */
@Service
public class LdapUserService {

	/**
	 * How often the lookup reads the users again when another login changed them after the read, for example it made
	 * the user of the same LDAP account.
	 */
	private static final int LDAP_USER_ATTEMPTS = 3;

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final Clock clock;

	LdapUserService(UserRepository users, CurrentTenant currentTenant, Clock clock) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.clock = clock;
	}

	/**
	 * The OpenCelium user of the LDAP account of a correct LDAP login, in the current tenant:
	 * <ol>
	 * <li>The user with the LDAP link of the DN. A DN that differs only in upper case and lower case, or in the spaces
	 * around the separators, is the same DN ({@link UserDocument#standardDn}). The user keeps its username and its
	 * email, also when the LDAP account has other values now.</li>
	 * <li>Else a new user with that LDAP link: it has no role and no password, and it is not locked, so only the LDAP
	 * login of the link logs it in. It gets the username and the email of the LDAP account, the email in lower case, or
	 * no email when the LDAP account has none.</li>
	 * </ol>
	 * The unique index of the LDAP link refuses a second user for the link, so of 2 logins of the same LDAP account that
	 * make a user at the same time, both get the user that was stored first. A user that the lookup finds must not be
	 * locked. A new user must not take the username or the email of another user, so that they stay with their owner;
	 * when both are taken, the refusal is that of the username. Core makes no user and changes no user when it refuses.
	 *
	 * @param identity the LDAP account of the login
	 * @return the OpenCelium user, as the login starts its session
	 * @throws UserLockedException      when the user with the LDAP link is locked
	 * @throws UsernameTakenException   when the new user needs the username of the LDAP account and another user has it,
	 *                                  compared exactly, or has it as its email, compared without a difference between
	 *                                  upper case and lower case
	 * @throws EmailTakenException      when the new user needs the email of the LDAP account and another user has it,
	 *                                  compared without a difference between upper case and lower case
	 * @throws IllegalArgumentException when the DN of the LDAP account is not a valid DN
	 * @throws IllegalStateException    when the logins that run at the same time change the users on each attempt, so
	 *                                  that the lookup finds no user and makes none
	 */
	public LdapUser findOrCreateByLdapLink(LdapIdentity identity) {
		var link = new UserDocument.LdapLink(identity.directoryId(), identity.dn());
		String email = identity.email() == null || identity.email().isBlank() ? null
				: UserDocument.lowerCaseEmail(identity.email());
		for (int attempt = 0; attempt < LDAP_USER_ATTEMPTS; attempt++) {
			Optional<UserDocument> user = findOrCreateByLdapLinkOnce(link, identity.username(), email);
			if (user.isPresent()) {
				return ldapUserOf(user.get());
			}
		}
		throw new IllegalStateException("No OpenCelium user for an LDAP login after " + LDAP_USER_ATTEMPTS
				+ " attempts.");
	}

	/**
	 * 1 attempt of the lookup, which reads the users again.
	 *
	 * @param email the email of the LDAP account in lower case, or {@code null} when it has none
	 * @return the user, or nothing when an index refused the new user
	 */
	private Optional<UserDocument> findOrCreateByLdapLinkOnce(UserDocument.LdapLink link, String username,
			String email) {
		Optional<UserDocument> linked = users.findByLdapLink(link);
		if (linked.isPresent()) {
			if (linked.get().locked()) {
				throw new UserLockedException();
			}
			return linked;
		}
		// A login looks up a name as a username before it looks it up as an email: a username that is the email of
		// another user would take the login of that user by email.
		if (users.findByUsername(username).isPresent()
				|| users.findByEmail(UserDocument.lowerCaseEmail(username)).isPresent()) {
			throw new UsernameTakenException();
		}
		if (email != null && users.findByEmail(email).isPresent()) {
			throw new EmailTakenException();
		}
		try {
			return Optional.of(users.insert(new UserDocument(null, currentTenant.get().value(), username, email, null,
					Set.of(), false, clock.instant(), List.of(), null, link)));
		}
		catch (DuplicateKeyException ex) {
			// An index refused the user: another login made the user of the LDAP link, or took the username or the
			// email, after the reads. The next attempt finds out which.
			return Optional.empty();
		}
	}

	private static LdapUser ldapUserOf(UserDocument user) {
		return new LdapUser(user.id(), TenantId.of(user.tenantId()), user.username(), user.roles());
	}

}
