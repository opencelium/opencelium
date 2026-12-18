package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rule "tenant admin" with the stored sender: a sender passes it only when its session JWT passes the rule "tenant
 * admin" and the database still holds the sender as an OpenCelium user that is not locked and has the role
 * {@code ADMIN}. A lock and a removed role {@code ADMIN} apply at once, before the next refresh; a role {@code ADMIN}
 * that the sender got after its login applies only at the next refresh. In the self-host mode the rule reads the
 * stored sender for each authenticated login, so a sender that the database does not hold any more is refused as a
 * request without a valid token, whatever roles its session JWT holds. In the cloud mode nobody passes the rule, and a
 * sender that the database does not hold is refused as each other sender. A request without a login, or with a login
 * that is not authenticated, does not pass, also when the database does not hold its name.
 * <p>
 * The stored senders are a fake of the contract: a map from the user ID to the stored lock state and roles. The user ID
 * of a login is its name, as the session JWT gives it.
 */
class StoredTenantAdminTest {

	private static final String SENDER = "user-1";

	private final Map<String, StoredSender> stored = new HashMap<>();

	private final StoredSenders senders = userId -> Optional.ofNullable(stored.get(userId));

	@Test
	void checkPassesWhenTheSessionJwtAndTheStoredSenderHaveTheAdminRoleInTheSelfHostMode() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));

		assertThat(selfHostRule().check(login(SENDER, "ROLE_ADMIN"))).isTrue();
	}

	@Test
	void checkPassesWhenTheStoredSenderHasTheAdminRoleAndTheMemberRole() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN, Roles.MEMBER)));

		assertThat(selfHostRule().check(login(SENDER, "ROLE_ADMIN", "ROLE_MEMBER"))).isTrue();
	}

	@Test
	void checkRefusesWhenTheStoredSenderLostTheAdminRoleAfterTheLogin() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.MEMBER)));
		stored.put("user-2", new StoredSender(false, Set.of()));
		var rule = selfHostRule();

		assertThat(rule.check(login(SENDER, "ROLE_ADMIN"))).as("a stored sender with the role MEMBER only").isFalse();
		assertThat(rule.check(login("user-2", "ROLE_ADMIN"))).as("a stored sender without a role").isFalse();
	}

	@Test
	void checkRefusesWhenTheStoredSenderIsLocked() {
		stored.put(SENDER, new StoredSender(true, Set.of(Roles.ADMIN)));

		assertThat(selfHostRule().check(login(SENDER, "ROLE_ADMIN"))).isFalse();
	}

	@Test
	void checkThrowsUnknownSenderExceptionWhenTheTenantHasNoStoredUserWithTheUserIdOfTheSessionJwt() {
		stored.put("user-2", new StoredSender(false, Set.of(Roles.ADMIN)));
		var rule = selfHostRule();
		Authentication deletedAdmin = login(SENDER, "ROLE_ADMIN");

		assertThatThrownBy(() -> rule.check(deletedAdmin)).isInstanceOf(UnknownSenderException.class);
	}

	@Test
	void checkThrowsUnknownSenderExceptionWhenTheSessionJwtHasTheRoleMemberOnlyAndNoUserIsStored() {
		var rule = selfHostRule();
		Authentication deletedMember = login(SENDER, "ROLE_MEMBER");

		assertThatThrownBy(() -> rule.check(deletedMember)).isInstanceOf(UnknownSenderException.class);
	}

	@Test
	void checkThrowsUnknownSenderExceptionWhenTheSessionJwtHasNoRoleAndNoUserIsStored() {
		var rule = selfHostRule();
		Authentication deletedUserWithoutRole = login(SENDER);

		assertThatThrownBy(() -> rule.check(deletedUserWithoutRole)).isInstanceOf(UnknownSenderException.class);
	}

	@Test
	void checkRefusesWhenTheSessionJwtHasNoAdminRoleAndTheStoredSenderGotItAfterTheLogin() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));

		assertThat(selfHostRule().check(login(SENDER, "ROLE_MEMBER"))).isFalse();
	}

	@Test
	void checkRefusesWhenTheModeIsCloud() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));
		var rule = new StoredTenantAdmin(DeploymentMode.CLOUD, senders);

		assertThat(rule.check(login(SENDER, "ROLE_ADMIN"))).as("a stored admin").isFalse();
		assertThat(rule.check(login("user-2", "ROLE_ADMIN"))).as("a sender that the database does not hold").isFalse();
	}

	@Test
	void checkRefusesWhenThereIsNoLogin() {
		assertThat(selfHostRule().check(null)).isFalse();
	}

	@Test
	void checkRefusesWhenTheLoginWithTheAdminRoleIsNotAuthenticated() {
		var notAuthenticated = new TestingAuthenticationToken(SENDER, null, "ROLE_ADMIN");
		notAuthenticated.setAuthenticated(false);

		assertThat(selfHostRule().check(notAuthenticated)).isFalse();
	}

	private StoredTenantAdmin selfHostRule() {
		return new StoredTenantAdmin(DeploymentMode.SELF_HOST, senders);
	}

	/**
	 * An authenticated login whose name is the user ID, with the authorities that the authentication gives for the
	 * roles of a session JWT.
	 */
	private static Authentication login(String userId, String... authorities) {
		return UsernamePasswordAuthenticationToken.authenticated(userId, null,
				Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
	}

}
