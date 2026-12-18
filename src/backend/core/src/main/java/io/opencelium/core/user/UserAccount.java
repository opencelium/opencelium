package io.opencelium.core.user;

import java.util.List;
import java.util.Set;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

/**
 * A user of the current tenant, as the authentication reads it for a login, a session and the TOTP second factor. It
 * holds the password hash, never the password.
 *
 * @param id           the user ID
 * @param tenantId     the tenant of the user
 * @param username     the username, unique in the tenant
 * @param email        the email in lower case, or {@code null} when the user has none
 * @param passwordHash the password hash in Spring Security's {@code {algorithm}hash} format, or {@code null} for a user
 *                     that logs in at an IdP or an LDAP directory
 * @param roles        the roles of the user
 * @param locked       login refused
 * @param local        whether the user is a local OpenCelium user: it has a password in core, and no OIDC link
 * @param ldapLink     the account in the LDAP directory that logs in as this user, or {@code null} for a user that an
 *                     LDAP login did not make
 * @param totp         the TOTP second factor of the user, or {@code null} when the user has no TOTP data
 */
public record UserAccount(String id, TenantId tenantId, String username, String email, String passwordHash,
		Set<String> roles, boolean locked, boolean local, LdapLink ldapLink, Totp totp) {

	public UserAccount {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	/** Whether the user confirmed a TOTP setup: false without TOTP data and during an unconfirmed setup. */
	public boolean isTotpOn() {
		return totp != null && totp.state() == TotpState.ON;
	}

	/** Without the password hash. */
	@Override
	public String toString() {
		return "UserAccount[id=" + id + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + "]";
	}

	/**
	 * The account of a person in 1 LDAP directory of the installation.
	 *
	 * @param directoryId the ID of the LDAP configuration of the LDAP directory that holds the LDAP account
	 * @param dn          the DN of the LDAP account, in the form in which core keeps and compares it
	 */
	public record LdapLink(String directoryId, String dn) {

		/** Without the DN: a DN names a person. */
		@Override
		public String toString() {
			return "LdapLink[directoryId=" + directoryId + ", dn=****]";
		}

	}

	/**
	 * The TOTP second factor of a user. It holds secret references, never a TOTP secret and never a recovery code.
	 *
	 * @param state         the state of the TOTP second factor
	 * @param secret        the secret reference of the TOTP secret, a secret of the tenant of the user
	 * @param recoveryCodes the secret references of the recovery codes that are still unused; empty while the setup is
	 *                      not confirmed
	 */
	public record Totp(TotpState state, SecretReference secret, List<SecretReference> recoveryCodes) {

		public Totp {
			recoveryCodes = recoveryCodes == null ? List.of() : List.copyOf(recoveryCodes);
		}

	}

}
