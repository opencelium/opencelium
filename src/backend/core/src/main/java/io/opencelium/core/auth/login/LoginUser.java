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

record LoginUser(String userId, TenantId tenantId, String username, String passwordHash, Set<String> roles,
		boolean locked, boolean totpOn, String ldapLinkDirectoryId, String ldapLinkDn) implements UserDetails {

	LoginUser {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	LoginUser(String userId, TenantId tenantId, String username, String passwordHash, Set<String> roles,
			boolean locked, boolean totpOn) {
		this(userId, tenantId, username, passwordHash, roles, locked, totpOn, null, null);
	}

	static LoginUser of(UserAccount user) {
		UserAccount.LdapLink link = user.ldapLink();
		// A user with an OIDC link can still have a password hash from the time before the link, and it logs in only
		// through its OIDC provider.
		String passwordHash = user.local() ? user.passwordHash() : null;
		return new LoginUser(user.id(), user.tenantId(), user.username(), passwordHash, user.roles(),
				user.locked(), user.isTotpOn(), link == null ? null : link.directoryId(),
				link == null ? null : link.dn());
	}

	/** An LDAP login has no TOTP, and the lock of the user is examined before this call. */
	static LoginUser of(LdapUser user) {
		return new LoginUser(user.id(), user.tenantId(), user.username(), null, user.roles(), false, false);
	}

	LdapUser ldapUser() {
		return new LdapUser(userId, tenantId, username, roles);
	}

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

	/** Without the password hash and the DN of the LDAP link: a log line can show this text. */
	@Override
	public String toString() {
		return "LoginUser[userId=" + userId + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + ", totpOn=" + totpOn + "]";
	}

}
