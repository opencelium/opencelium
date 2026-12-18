package io.opencelium.core.user;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A user as the authentication reads it holds the password hash and the DN of its LDAP account, so its text form, which
 * a log line or an error can show, leaves both out.
 */
class UserAccountTest {

	private static final String PASSWORD_HASH = "{bcrypt}not-a-hash";

	private static final String DN = "cn=jdoe,ou=people,dc=example,dc=com";

	@Test
	void toStringLeavesOutThePasswordHashAndTheDn() {
		var user = new UserAccount("user-1", TenantId.SELF_HOST, "jdoe", "jdoe@example.com", PASSWORD_HASH,
				Set.of("ADMIN"), false, true, new UserAccount.LdapLink("corp", DN),
				new UserAccount.Totp(TotpState.ON, new SecretReference(TenantId.SELF_HOST, "totp-secret-1"), List.of()));

		assertThat(user.toString()).contains("user-1", "jdoe").doesNotContain(PASSWORD_HASH, DN);
		assertThat(user.ldapLink().toString()).contains("corp").doesNotContain(DN);
	}

	@Test
	void isTotpOnReturnsFalseDuringAnUnconfirmedSetup() {
		var user = new UserAccount("user-1", TenantId.SELF_HOST, "jdoe", null, PASSWORD_HASH, Set.of(), false, true,
				null, new UserAccount.Totp(TotpState.SETUP, new SecretReference(TenantId.SELF_HOST, "totp-secret-1"),
						List.of()));

		assertThat(user.isTotpOn()).isFalse();
	}

}
