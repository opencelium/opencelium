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
 * An OpenCelium user with the role {@code MEMBER}, the role {@code ADMIN} or both passes the rule "member", which
 * permits the make of an invoker or a connector. A login without a role, with another role, a login that is not
 * authenticated, and no login do not pass it.
 * <p>
 * In the self-host mode, a sender that the database does not hold any more is refused as a request without a valid
 * token, whatever roles its session JWT holds. This is the only effect of the stored sender: the roles are those of the
 * session JWT, so a sender that was locked or that lost its roles after its login still passes, and a role that a
 * sender got after its login does not count, until the next refresh. In the cloud mode the rule reads no stored sender.
 * <p>
 * The stored senders are a fake of the contract: a map from the user ID to the stored lock state and roles. The user ID
 * of a login is its name, as the session JWT gives it. The database holds the sender of each case as a member that is
 * not locked, unless the case changes it.
 */
class MemberTest {

	private static final String SENDER = "user-1";

	/** The authorities of a session JWT for each combination of the 2 roles. */
	static final List<List<String>> AUTHORITIES_OF_EACH_SESSION_JWT = List.of(List.of(), List.of("ROLE_MEMBER"),
			List.of("ROLE_ADMIN"), List.of("ROLE_ADMIN", "ROLE_MEMBER"));

	private final Map<String, StoredSender> stored = new HashMap<>();

	private final Member rule = new Member(DeploymentMode.SELF_HOST,
			userId -> Optional.ofNullable(stored.get(userId)));

	@BeforeEach
	void storeTheSender() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.MEMBER)));
	}

	@Test
	void checkPassesWhenTheUserHasTheMemberRole() {
		assertThat(rule.check(withAuthorities("ROLE_MEMBER"))).isTrue();
	}

	@Test
	void checkPassesWhenTheUserHasTheAdminRole() {
		assertThat(rule.check(withAuthorities("ROLE_ADMIN"))).isTrue();
	}

	@Test
	void checkPassesWhenTheUserHasTheAdminRoleAndTheMemberRole() {
		assertThat(rule.check(withAuthorities("ROLE_ADMIN", "ROLE_MEMBER"))).isTrue();
	}

	@Test
	void checkRefusesWhenTheUserHasNoRole() {
		assertThat(rule.check(withAuthorities())).isFalse();
	}

	@Test
	void checkRefusesWhenTheUserHasOnlyAnotherRole() {
		assertThat(rule.check(withAuthorities("ROLE_EDITOR"))).isFalse();
	}

	@Test
	void checkRefusesWhenThereIsNoLogin() {
		assertThat(rule.check(null)).isFalse();
	}

	/** The database holds no OpenCelium user with the name of the login, but the login is no session JWT. */
	@Test
	void checkRefusesWhenTheLoginWithTheMemberRoleIsNotAuthenticated() {
		var notAuthenticated = new TestingAuthenticationToken("user-5", null, "ROLE_MEMBER");
		notAuthenticated.setAuthenticated(false);

		assertThat(rule.check(notAuthenticated)).isFalse();
	}

	@ParameterizedTest(name = "{0}")
	@FieldSource("AUTHORITIES_OF_EACH_SESSION_JWT")
	void checkThrowsUnknownSenderExceptionWhenTheTenantHasNoStoredUserWithTheUserIdOfTheSessionJwt(
			List<String> authorities) {
		stored.clear();
		stored.put("user-2", new StoredSender(false, Set.of(Roles.ADMIN, Roles.MEMBER)));
		Authentication deletedSender = withAuthorities(authorities.toArray(String[]::new));

		assertThatThrownBy(() -> rule.check(deletedSender)).isExactlyInstanceOf(UnknownSenderException.class);
	}

	@Test
	void checkPassesWhenTheStoredSenderWasLockedAfterTheLogin() {
		stored.put(SENDER, new StoredSender(true, Set.of(Roles.MEMBER)));

		assertThat(rule.check(withAuthorities("ROLE_MEMBER"))).isTrue();
	}

	@Test
	void checkPassesWhenTheStoredSenderLostItsRolesAfterTheLogin() {
		stored.put(SENDER, new StoredSender(false, Set.of()));

		assertThat(rule.check(withAuthorities("ROLE_MEMBER"))).as("the role MEMBER of the session JWT").isTrue();
		assertThat(rule.check(withAuthorities("ROLE_ADMIN"))).as("the role ADMIN of the session JWT").isTrue();
	}

	@Test
	void checkGivesTheResultOfTheSessionJwtWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		var cloudRule = new Member(DeploymentMode.CLOUD, userId -> {
			throw new AssertionError("The cloud mode reads no stored sender.");
		});

		assertThat(cloudRule.check(withAuthorities("ROLE_MEMBER"))).as("a session JWT with the role MEMBER").isTrue();
		assertThat(cloudRule.check(withAuthorities("ROLE_ADMIN"))).as("a session JWT with the role ADMIN").isTrue();
		assertThat(cloudRule.check(withAuthorities())).as("a session JWT without a role").isFalse();
	}

	/** An authenticated login of the sender, with the authorities that the authentication gives for the roles. */
	private static Authentication withAuthorities(String... authorities) {
		return UsernamePasswordAuthenticationToken.authenticated(SENDER, null,
				Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
	}

}
