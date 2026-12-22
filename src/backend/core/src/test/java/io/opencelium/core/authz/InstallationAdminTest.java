package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Only an admin of a self-host installation passes the rule for the settings of the installation: its session JWT has
 * the role {@code ADMIN}, and the database still holds it as an OpenCelium user that is not locked and has the role
 * {@code ADMIN}. A lock and a removed role apply at once, before the next refresh; a role that the sender got after its
 * login applies only at the next refresh. A sender that the database does not hold any more is refused as a request
 * without a valid token, whatever roles its session JWT holds. In the cloud mode nobody passes the rule, also an admin
 * of a tenant, and the rule reads no stored sender. A request without a login, or with a login that is not
 * authenticated, does not pass.
 * <p>
 * The stored senders are a fake of the contract: a map from the user ID to the stored lock state and roles. The user ID
 * of a login is its name, as the session JWT gives it. The database holds the sender of each case as an unlocked admin,
 * unless the case changes it.
 */
class InstallationAdminTest {

	private static final String SENDER = "user-1";

	/** The authorities of a session JWT for each combination of the 2 roles. */
	static final List<List<String>> AUTHORITIES_OF_EACH_SESSION_JWT = List.of(List.of(), List.of("ROLE_MEMBER"),
			List.of("ROLE_ADMIN"), List.of("ROLE_ADMIN", "ROLE_MEMBER"));

	private final Map<String, StoredSender> stored = new HashMap<>();

	private final InstallationAdmin rule = new InstallationAdmin(DeploymentMode.SELF_HOST,
			userId -> Optional.ofNullable(stored.get(userId)));

	@BeforeEach
	void storeTheSenderAsAnUnlockedAdmin() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));
	}

	@Test
	void checkPassesWhenTheSessionJwtAndTheStoredSenderHaveTheAdminRoleInTheSelfHostMode() {
		assertThat(rule.check(login("ROLE_ADMIN"))).isTrue();
	}

	@Test
	void checkRefusesWhenTheSessionJwtHasNoAdminRole() {
		assertThat(rule.check(login())).as("a session JWT without a role").isFalse();
		assertThat(rule.check(login("ROLE_EDITOR"))).as("a session JWT with another role").isFalse();
		assertThat(rule.check(null)).as("a request without a login").isFalse();
	}

	@Test
	void checkRefusesWhenTheLoginWithTheAdminRoleIsNotAuthenticated() {
		var notAuthenticated = new TestingAuthenticationToken(SENDER, null, "ROLE_ADMIN");
		notAuthenticated.setAuthenticated(false);

		assertThat(rule.check(notAuthenticated)).isFalse();
	}

	@Test
	void checkRefusesWhenTheStoredSenderWasLockedAfterTheLogin() {
		stored.put(SENDER, new StoredSender(true, Set.of(Roles.ADMIN)));

		assertThat(rule.check(login("ROLE_ADMIN"))).isFalse();
	}

	@Test
	void checkRefusesWhenTheStoredSenderLostTheAdminRoleAfterTheLogin() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.MEMBER)));

		assertThat(rule.check(login("ROLE_ADMIN"))).isFalse();
	}

	@ParameterizedTest(name = "{0}")
	@FieldSource("AUTHORITIES_OF_EACH_SESSION_JWT")
	void checkThrowsUnknownSenderExceptionWhenTheTenantHasNoStoredUserWithTheUserIdOfTheSessionJwt(
			List<String> authorities) {
		stored.clear();
		stored.put("user-2", new StoredSender(false, Set.of(Roles.ADMIN)));
		Authentication deletedSender = login(authorities.toArray(String[]::new));

		assertThatThrownBy(() -> rule.check(deletedSender)).isExactlyInstanceOf(UnknownSenderException.class);
	}

	@Test
	void checkRefusesWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		var cloudRule = new InstallationAdmin(DeploymentMode.CLOUD, userId -> {
			throw new AssertionError("The cloud mode reads no stored sender.");
		});

		assertThat(cloudRule.check(login("ROLE_ADMIN"))).isFalse();
	}

	/** An authenticated login of the sender, with the authorities that the authentication gives for the roles. */
	private static Authentication login(String... authorities) {
		return UsernamePasswordAuthenticationToken.authenticated(SENDER, null,
				Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
	}

}
