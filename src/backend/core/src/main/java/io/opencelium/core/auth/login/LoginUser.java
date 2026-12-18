package io.opencelium.core.auth.login;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.session.AuthenticatedUser;
import io.opencelium.core.user.LdapUser;
import io.opencelium.core.user.UserAccount;

/**
 * The OpenCelium user of a login, as the local login strategy compares the password with it. After a successful login
 * the session starts for this user ({@link #authenticated()}). It has no authorities: the permissions are not part of
 * the authentication.
 *
 * @param passwordHash the password hash of the user, never the password; {@link #toString()} does not show it
 * @param locked       a locked user starts no session
 * @param totpOn       the user confirmed a TOTP setup, so a correct password gives a TOTP challenge and no session
 * @param ldapLinkDirectoryId the directory ID of the LDAP link of the user, or {@code null} for a user without an LDAP
 *                            link
 * @param ldapLinkDn          the DN of the LDAP link of the user, or {@code null} for a user without an LDAP link;
 *                            only the LDAP login strategy logs in a user with an LDAP link. {@link #toString()} does
 *                            not show it.
 */
record LoginUser(String userId, TenantId tenantId, String username, String passwordHash, Set<String> roles,
		boolean locked, boolean totpOn, String ldapLinkDirectoryId, String ldapLinkDn) implements UserDetails {

	LoginUser {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	/** A user without an LDAP link. */
	LoginUser(String userId, TenantId tenantId, String username, String passwordHash, Set<String> roles,
			boolean locked, boolean totpOn) {
		this(userId, tenantId, username, passwordHash, roles, locked, totpOn, null, null);
	}

	/**
	 * The user of the local login strategy. A user with an OIDC link logs in only through an OIDC provider, also when it
	 * kept a password hash from the time before the link: its login user has no password hash, so that the local login
	 * strategy refuses each password as a wrong one.
	 */
	static LoginUser of(UserAccount user) {
		UserAccount.LdapLink link = user.ldapLink();
		String passwordHash = user.local() ? user.passwordHash() : null;
		return new LoginUser(user.id(), user.tenantId(), user.username(), passwordHash, user.roles(),
				user.locked(), user.isTotpOn(), link == null ? null : link.directoryId(),
				link == null ? null : link.dn());
	}

	/**
	 * The user of a correct LDAP login, for the start of its session: the LDAP login strategy compares no password in
	 * core, and an LDAP login has no TOTP.
	 */
	static LoginUser of(LdapUser user) {
		return new LoginUser(user.id(), user.tenantId(), user.username(), null, user.roles(), false, false);
	}

	/** The user for the LDAP login strategy, which gives it back after a correct LDAP password. */
	LdapUser ldapUser() {
		return new LdapUser(userId, tenantId, username, roles);
	}

	/** The user for the start of a session: without the password hash, the lock and the TOTP state. */
	AuthenticatedUser authenticated() {
		return new AuthenticatedUser(userId, tenantId, roles);
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return List.of();
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	@Override
	public String getUsername() {
		return username;
	}

	@Override
	public boolean isAccountNonLocked() {
		return !locked;
	}

	/** Without the password hash and without the DN of the LDAP link. */
	@Override
	public String toString() {
		return "LoginUser[userId=" + userId + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + ", totpOn=" + totpOn + "]";
	}

}
