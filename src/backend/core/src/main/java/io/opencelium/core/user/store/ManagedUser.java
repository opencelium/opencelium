package io.opencelium.core.user.store;

import java.util.Objects;
import java.util.Set;

/**
 * An OpenCelium user of the current tenant as an admin manages it: the data of the user document that an admin sees,
 * and no password hash, no link of an IdP or of an LDAP directory and no secret reference of TOTP.
 *
 * @param id            the user ID
 * @param username      the username
 * @param email         the email in lower case, or {@code null} when the user has none
 * @param roles         the roles of the user; empty for a user without a role
 * @param locked        whether the user starts no session: it is locked, or a delete of it is running or stopped
 * @param totpOn        whether the user confirmed a TOTP setup: false without TOTP data and during an unconfirmed setup
 * @param loginStrategy the login strategy of the user
 */
public record ManagedUser(String id, String username, String email, Set<String> roles, boolean locked, boolean totpOn,
		LoginStrategy loginStrategy) {

	public ManagedUser {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(username, "username");
		Objects.requireNonNull(loginStrategy, "loginStrategy");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	/**
	 * The user of the document. A link to an LDAP directory means the LDAP strategy, a link to an IdP means the OIDC
	 * strategy, and a user without a link logs in with its password in core.
	 */
	static ManagedUser of(UserDocument user) {
		LoginStrategy strategy = user.ldapLink() != null ? LoginStrategy.LDAP
				: !user.oidcLinks().isEmpty() ? LoginStrategy.OIDC : LoginStrategy.LOCAL;
		return new ManagedUser(user.id(), user.username(), user.email(), user.roles(), user.isLoginRefused(),
				user.isTotpOn(), strategy);
	}

	/** Without the username and the email: a username can be an email, and Spring writes a body to the log. */
	@Override
	public String toString() {
		return "ManagedUser[id=" + id + ", roles=" + roles + ", locked=" + locked + "]";
	}

}
