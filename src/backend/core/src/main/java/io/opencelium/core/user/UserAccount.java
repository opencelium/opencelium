package io.opencelium.core.user;

import java.util.List;
import java.util.Set;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

public record UserAccount(String id, TenantId tenantId, String username, String email, String passwordHash,
		Set<String> roles, boolean locked, boolean local, LdapLink ldapLink, Totp totp) {

	public UserAccount {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	public boolean isTotpOn() {
		return totp != null && totp.state() == TotpState.ON;
	}

	@Override
	public String toString() {
		// Without the password hash and the email: a log line can show this text.
		return "UserAccount[id=" + id + ", tenant=" + tenantId + ", username=" + username + ", roles=" + roles
				+ ", locked=" + locked + "]";
	}

	public record LdapLink(String directoryId, String dn) {

		@Override
		public String toString() {
			return "LdapLink[directoryId=" + directoryId + ", dn=****]";
		}

	}

	public record Totp(TotpState state, SecretReference secret, List<SecretReference> recoveryCodes) {

		public Totp {
			recoveryCodes = recoveryCodes == null ? List.of() : List.copyOf(recoveryCodes);
		}

	}

}
