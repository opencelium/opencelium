package io.opencelium.core.user.store;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.authz.ResourceAccessFixture;
import io.opencelium.core.authz.StoredSender;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The access rule of the icons of the OpenCelium users. The path names the OpenCelium user by {@code me} or by its
 * user ID. Each OpenCelium user of the tenant reads the icon of each other, and only the OpenCelium user itself
 * changes its icon: the change of the icon of another OpenCelium user gets the access-denied exception of the access
 * control, also for the tenant admin, which the access-denied handler answers with 403. A user ID that no OpenCelium
 * user of the current tenant has gives no subject, for a read and for a change, so that the endpoint answers with 404
 * as for an OpenCelium user without an icon. The subject is the stored user ID of the user that core found, also when
 * the path gives it in upper case.
 * <p>
 * A sender that is no OpenCelium user of the tenant, for example a deleted user with a valid session JWT, gets no
 * subject for a read. In the self-host mode the change of an icon by such a sender gets an authentication error, which
 * the security filter chain answers with 401 as a request without a valid token. A sender that was locked after its
 * login gets the access-denied exception, but a sender that only lost its roles still changes its icon. In the cloud
 * mode the change reads no stored sender and gets no subject.
 * <p>
 * The user lookup is a stub with 2 OpenCelium users of the tenant; a user of another tenant is unknown to it, as the
 * tenant-document access makes it. The stored senders are a fake of the contract with the same 2 OpenCelium users. The
 * access control is the real one, of the self-host mode unless a case names the cloud mode, and the tests put the login
 * of the sender into the security context, as the authentication does for a request.
 */
class UserIconAccessTest {

	private static final String ANNA = "6750a1b2c3d4e5f6a7b8c9d0";

	private static final String BEN = "6750a1b2c3d4e5f6a7b8c9d1";

	/** The user ID of no OpenCelium user of the tenant. */
	private static final String UNKNOWN = "6750a1b2c3d4e5f6a7b8c9d2";

	private static final String ME = "me";

	/** The authority that the authentication gives an OpenCelium user with the role {@code ADMIN}. */
	private static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

	/** The authority that the authentication gives an OpenCelium user with the role {@code MEMBER}. */
	private static final String MEMBER_AUTHORITY = "ROLE_MEMBER";

	private final UserService users = mock(UserService.class);

	private final Map<String, StoredSender> storedSenders = new HashMap<>();

	private final UserIconAccess access = new UserIconAccess(users, ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
			userId -> Optional.ofNullable(storedSenders.get(userId))));

	@BeforeEach
	void storeTwoUsersOfTheTenant() {
		when(users.findById(anyString())).thenReturn(Optional.empty());
		when(users.findById(ANNA)).thenReturn(Optional.of(user(ANNA, "anna")));
		when(users.findById(BEN)).thenReturn(Optional.of(user(BEN, "ben")));
		storedSenders.put(ANNA, new StoredSender(false, Set.of()));
		storedSenders.put(BEN, new StoredSender(false, Set.of()));
	}

	@AfterEach
	void clearTheLogin() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void kindGivesTheUsers() {
		assertThat(access.kind()).isEqualTo(IconKind.USERS);
	}

	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesTheSenderWhenThePathNamesMe(IconOperation operation) {
		logIn(ANNA);

		assertThat(access.subjectOf(ANNA, ME, operation)).contains(ANNA);
	}

	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesTheSenderWhenThePathNamesTheUserIdOfTheSender(IconOperation operation) {
		logIn(ANNA);

		assertThat(access.subjectOf(ANNA, ANNA, operation)).contains(ANNA);
	}

	@Test
	void subjectOfGivesTheOtherUserWhenTheSenderReadsTheIconOfAnotherUserOfTheTenant() {
		logIn(BEN);

		assertThat(access.subjectOf(BEN, ANNA, IconOperation.READ)).contains(ANNA);
	}

	@Test
	void subjectOfThrowsAccessDeniedWithoutAKeyWhenTheSenderChangesTheIconOfAnotherUserOfTheTenant() {
		logIn(BEN);

		assertThatThrownBy(() -> access.subjectOf(BEN, ANNA, IconOperation.CHANGE))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.satisfies(refusal -> assertThat(((ResourceAccessDeniedException) refusal).keys())
				.as("the keys of the refused resources").isEqualTo(List.of()));
	}

	@Test
	void subjectOfThrowsAccessDeniedWhenTheTenantAdminChangesTheIconOfAnotherUser() {
		logIn(BEN, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> access.subjectOf(BEN, ANNA, IconOperation.CHANGE))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesNothingWhenNoUserOfTheTenantHasTheUserId(IconOperation operation) {
		logIn(ANNA);

		assertThat(access.subjectOf(ANNA, UNKNOWN, operation)).isEmpty();
	}

	/**
	 * A session JWT outlives the delete of its OpenCelium user, so the sender of a request can be an OpenCelium user that
	 * no longer exists.
	 */
	@Test
	void subjectOfGivesNothingWhenTheSenderOfAReadIsNoUserOfTheTenant() {
		logIn(UNKNOWN);

		assertThat(access.subjectOf(UNKNOWN, ME, IconOperation.READ)).as("the path me").isEmpty();
		assertThat(access.subjectOf(UNKNOWN, ANNA, IconOperation.READ)).as("the path with the user ID of another user")
			.isEmpty();
	}

	/**
	 * The path names the sender by {@code me} and by its user ID, and another OpenCelium user of the tenant: a deleted
	 * sender gets the same error for each path.
	 */
	@ParameterizedTest
	@ValueSource(strings = { ME, UNKNOWN, ANNA })
	void subjectOfThrowsAnAuthenticationErrorWhenTheSenderOfAChangeIsNoUserOfTheTenant(String id) {
		logIn(UNKNOWN);

		assertThatThrownBy(() -> access.subjectOf(UNKNOWN, id, IconOperation.CHANGE))
			.isInstanceOf(AuthenticationException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { ME, ANNA })
	void subjectOfThrowsAccessDeniedOnlyForAChangeWhenTheSenderWasLockedAfterTheLogin(String id) {
		storedSenders.put(ANNA, new StoredSender(true, Set.of()));
		logIn(ANNA, MEMBER_AUTHORITY);

		assertThatThrownBy(() -> access.subjectOf(ANNA, id, IconOperation.CHANGE))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
		assertThat(access.subjectOf(ANNA, id, IconOperation.READ)).as("the subject of a read").contains(ANNA);
	}

	/** An unknown user ID gives a locked sender the same answer as for a read. */
	@Test
	void subjectOfGivesNothingWhenALockedSenderChangesTheIconOfAnUnknownUser() {
		storedSenders.put(ANNA, new StoredSender(true, Set.of()));
		logIn(ANNA, MEMBER_AUTHORITY);

		assertThat(access.subjectOf(ANNA, UNKNOWN, IconOperation.CHANGE)).isEmpty();
	}

	@Test
	void subjectOfGivesTheSenderWhenTheSenderOfAChangeLostItsRolesAfterTheLogin() {
		storedSenders.put(ANNA, new StoredSender(false, Set.of()));
		logIn(ANNA, MEMBER_AUTHORITY);

		assertThat(access.subjectOf(ANNA, ME, IconOperation.CHANGE)).contains(ANNA);
	}

	@Test
	void subjectOfGivesNothingWithoutAReadOfTheStoredSenderWhenTheSenderOfAChangeIsNoUserOfTheTenantInTheCloudMode() {
		var cloudAccess = new UserIconAccess(users, ResourceAccessFixture.of(DeploymentMode.CLOUD, userId -> {
			throw new AssertionError("The cloud mode reads no stored sender.");
		}));
		logIn(UNKNOWN);

		assertThat(cloudAccess.subjectOf(UNKNOWN, ME, IconOperation.CHANGE)).isEmpty();
	}

	/**
	 * The database finds a user by its ID also when the path gives the hexadecimal digits in upper case. The subject is
	 * the stored user ID of the user that core found, not the text of the path.
	 */
	@ParameterizedTest
	@EnumSource(IconOperation.class)
	void subjectOfGivesTheStoredUserIdWhenThePathNamesItInUpperCase(IconOperation operation) {
		String upperCase = ANNA.toUpperCase(Locale.ROOT);
		when(users.findById(upperCase)).thenReturn(Optional.of(user(ANNA, "anna")));
		logIn(ANNA);

		assertThat(access.subjectOf(ANNA, upperCase, operation)).contains(ANNA);
	}

	/** Puts the authenticated login of the OpenCelium user, with the authorities, into the security context. */
	private static void logIn(String userId, String... authorities) {
		SecurityContextHolder.getContext()
			.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId, null,
					Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
	}

	private static UserAccount user(String id, String username) {
		return new UserAccount(id, TenantId.SELF_HOST, username, null, null, Set.of(), false, false, null, null);
	}

}
