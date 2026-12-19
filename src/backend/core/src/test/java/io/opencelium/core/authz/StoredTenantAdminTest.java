package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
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
 * A service asks the rule a second time, after a write that another request of the rule reads, for example the delete
 * mark of an OpenCelium user: the second ask reads the stored sender of the login of the current request again. It
 * passes only for a sender that is still an unlocked admin of the database. A sender that the database does not hold any
 * more, also a sender whose user document has a delete mark of another delete, gets the answer to a request without a
 * valid token; each other refusal is a refused permission, also a sender that was locked or lost the role {@code ADMIN}
 * after the first ask, a request in the cloud mode, and a request without a login.
 * <p>
 * The stored senders are a fake of the contract: a map from the user ID to the stored lock state and roles. The user ID
 * of a login is its name, as the session JWT gives it. A user document with a delete mark is not in the map, because
 * the contract gives no stored sender for it. The login of the current request is in the security context, which each
 * case clears after it.
 */
class StoredTenantAdminTest {

	private static final String SENDER = "user-1";

	private final Map<String, StoredSender> stored = new HashMap<>();

	private final StoredSenders senders = userId -> Optional.ofNullable(stored.get(userId));

	@AfterEach
	void clearTheLoginOfTheRequest() {
		SecurityContextHolder.clearContext();
	}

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

	@Test
	void requireLetsTheRequestContinueWhenTheStoredSenderIsStillAnUnlockedAdminAtTheSecondAsk() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));
		logInForTheRequest(login(SENDER, "ROLE_ADMIN"));
		var rule = selfHostRule();

		assertThatCode(rule::require).doesNotThrowAnyException();
	}

	@Test
	void requireThrowsUnknownSenderExceptionWhenTheTenantHoldsTheSenderNoMoreAtTheSecondAsk() {
		stored.put("user-2", new StoredSender(false, Set.of(Roles.ADMIN)));
		logInForTheRequest(login(SENDER, "ROLE_ADMIN"));
		var rule = selfHostRule();

		assertThatThrownBy(rule::require).isInstanceOf(UnknownSenderException.class);
	}

	@Test
	void requireThrowsAccessDeniedExceptionWhenTheStoredSenderWasLockedAfterTheFirstAsk() {
		stored.put(SENDER, new StoredSender(true, Set.of(Roles.ADMIN)));
		logInForTheRequest(login(SENDER, "ROLE_ADMIN"));
		var rule = selfHostRule();

		assertThatThrownBy(rule::require).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void requireThrowsAccessDeniedExceptionWhenTheStoredSenderLostTheAdminRoleAfterTheFirstAsk() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.MEMBER)));
		logInForTheRequest(login(SENDER, "ROLE_ADMIN"));
		var rule = selfHostRule();

		assertThatThrownBy(rule::require).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void requireThrowsAccessDeniedExceptionWhenTheModeIsCloud() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));
		logInForTheRequest(login(SENDER, "ROLE_ADMIN"));
		var rule = new StoredTenantAdmin(DeploymentMode.CLOUD, senders);

		assertThatThrownBy(rule::require).isInstanceOf(AccessDeniedException.class);
	}

	@Test
	void requireThrowsAccessDeniedExceptionWhenTheRequestHasNoLogin() {
		stored.put(SENDER, new StoredSender(false, Set.of(Roles.ADMIN)));
		var rule = selfHostRule();

		assertThatThrownBy(rule::require).isInstanceOf(AccessDeniedException.class);
	}

	/** Puts the login into the security context, as the security filter chain does for the request. */
	private static void logInForTheRequest(Authentication login) {
		SecurityContextHolder.getContext().setAuthentication(login);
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
