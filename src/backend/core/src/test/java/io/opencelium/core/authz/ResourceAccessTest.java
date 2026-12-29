package io.opencelium.core.authz;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The access control gives the access level of the OpenCelium user who sends a request when it contains the access
 * level that the operation needs. Without an access level it gives nothing, so that the feature answers as for an
 * unknown key. An access level that is too low gets the access-denied exception, which the access-denied handler
 * answers with the status code 403: the access levels View, Edit and Delete for an operation that needs Admin, such
 * as the read of the ACL entries. The refusal of a request on 1 resource names no key.
 * <p>
 * Without an operation, as for the access level that a list shows, the access control gives the highest access level
 * of the OpenCelium user: Admin for the owner, which no ACL entry changes, the access level of the ACL entry for that
 * user, and the access level of the ACL entry for each user of the tenant. Without one of these it gives nothing.
 * <p>
 * The rule "tenant admin" adds Admin on each resource for the OpenCelium user of the current request when the login of
 * the request has the role {@code ADMIN} in the self-host mode: also on a resource without an ACL entry for that user,
 * and above a lower ACL entry. A login without the role, and a login with the role in the cloud mode, get the access
 * level of the owner and the ACL entries only. The tests put the login of the request into the security context of
 * Spring Security, as the authentication does for a request, and clear it after each test.
 * <p>
 * For an operation that needs Admin, the rule "tenant admin" also needs the sender in the database, because an ACL entry
 * stays after the session JWT of the sender expires. A stored sender that is locked or that has no role {@code ADMIN}
 * gets the access level of the owner and the ACL entries only, and a sender that the database does not hold any more
 * gets the authentication error of a deleted sender. An operation that needs a lower access level, and the cloud mode,
 * read no stored sender. The same applies to the condition of a conditional write.
 * <p>
 * A resource that belongs to 1 OpenCelium user, for example the icon of an OpenCelium user, has no ACL: only that
 * OpenCelium user changes it. Another OpenCelium user gets the access-denied exception without a key, also the tenant
 * admin.
 * <p>
 * A request that keeps data for its sender needs a sender that the database still holds. In the self-host mode, a
 * sender that the database does not hold any more gets the authentication error of a deleted sender, which the security
 * filter chain answers with 401. A sender that is locked and has no role passes, and the cloud mode reads no stored
 * sender. The stored senders are a fake of the contract, which holds each sender unless a case gives another one.
 * <p>
 * The start and the stop of a run need a confirmed sender. In the self-host mode, a deleted sender gets the authentication
 * error of a deleted sender, also without the role {@code ADMIN} in the login. A sender with that role in the login gets
 * the access-denied exception when the stored sender is locked or has no such role. The lock state and the roles of each
 * other sender have no effect, and the cloud mode reads no stored sender. For an operation on 1 resource, only a delete
 * refuses the owner of the resource.
 * <p>
 * A change of a resource needs an active sender: a confirmed sender that is not locked, also the owner. A change of the ACL
 * entries needs only a stored sender that is not locked, because its access level Admin reads the stored role.
 */
class ResourceAccessTest {

	private static final String ANNA = "user-anna";

	private static final String BEN = "user-ben";

	private static final String CARL = "user-carl";

	/** The authority that the authentication gives an OpenCelium user with the role {@code ADMIN}. */
	private static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

	/** The database holds each sender as an admin that is not locked. */
	private static final StoredSenders EACH_USER_IS_STORED = userId -> Optional
		.of(new StoredSender(false, Set.of(Roles.ADMIN)));

	private static final StoredSenders NO_USER_IS_STORED = userId -> Optional.empty();

	private static final StoredSenders NO_READ = userId -> {
		throw new AssertionError("The access control read the stored sender.");
	};

	private final ResourceAccess access = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, EACH_USER_IS_STORED);

	@AfterEach
	void clearTheLogin() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void requireGivesAdminWhenTheOwnerSendsAnOperationThatNeedsAdmin() {
		AccessRule rule = new AccessRule(ANNA, List.of());

		assertThat(access.require(ANNA, rule, AccessLevel.ADMIN)).contains(AccessLevel.ADMIN);
	}

	@Test
	void requireGivesTheLevelOfTheEntryWhenItContainsTheNeededLevel() {
		AccessRule rule = new AccessRule(ANNA, List.of(userEntry(BEN, AccessLevel.EDIT)));

		assertThat(access.require(BEN, rule, AccessLevel.VIEW)).as("an operation that needs view")
			.contains(AccessLevel.EDIT);
		assertThat(access.require(BEN, rule, AccessLevel.EDIT)).as("an operation that needs edit")
			.contains(AccessLevel.EDIT);
	}

	@Test
	void requireGivesNothingWhenTheUserIsNotTheOwnerAndNoEntryNamesTheUser() {
		AccessRule rule = new AccessRule(ANNA, List.of(userEntry(BEN, AccessLevel.EDIT)));

		assertThat(access.require(CARL, rule, AccessLevel.VIEW)).as("an operation that needs view").isEmpty();
		assertThat(access.require(CARL, rule, AccessLevel.ADMIN)).as("an operation that needs admin").isEmpty();
	}

	@ParameterizedTest
	@EnumSource(value = AccessLevel.class, names = { "VIEW", "EDIT", "DELETE" })
	void requireThrowsAccessDeniedWithoutAKeyWhenTheEntryIsBelowTheNeededAdmin(AccessLevel level) {
		AccessRule rule = new AccessRule(ANNA, List.of(userEntry(BEN, level)));

		assertThatThrownBy(() -> access.require(BEN, rule, AccessLevel.ADMIN))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.as("an exception that the access-denied handler answers with 403")
			.isInstanceOf(AccessDeniedException.class)
			.asInstanceOf(type(ResourceAccessDeniedException.class))
			.extracting(ResourceAccessDeniedException::keys)
			.as("the keys of the refused resources")
			.isEqualTo(List.of());
	}

	/**
	 * @param description the case of the table
	 * @param rule        the owner and the ACL entries of the resource
	 * @param userId      the OpenCelium user whose access level the case asks for
	 * @param expected    the access level of the user; empty for no access
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("levelCases")
	void levelOfGivesTheHighestLevelOfTheOwnerAndTheEntriesOrNothingWhenNoneNamesTheUser(String description,
			AccessRule rule, String userId, Optional<AccessLevel> expected) {
		assertThat(access.levelOf(userId, rule)).as(description).isEqualTo(expected);
	}

	/**
	 * The table of the access level: the owner, an entry for 1 user, an entry for each user of the tenant, 2 entries
	 * where the higher access level applies in each direction and in each order of the list, and no entry for the user.
	 */
	static Stream<Arguments> levelCases() {
		return Stream.of(
				// the owner
				arguments("the owner without an ACL entry", rule(), ANNA, Optional.of(AccessLevel.ADMIN)),
				arguments("the owner with a lower ACL entry for everyone", rule(everyoneEntry(AccessLevel.VIEW)), ANNA,
						Optional.of(AccessLevel.ADMIN)),
				// an ACL entry for 1 user
				arguments("a user entry view", rule(userEntry(BEN, AccessLevel.VIEW)), BEN,
						Optional.of(AccessLevel.VIEW)),
				arguments("a user entry edit", rule(userEntry(BEN, AccessLevel.EDIT)), BEN,
						Optional.of(AccessLevel.EDIT)),
				arguments("a user entry delete", rule(userEntry(BEN, AccessLevel.DELETE)), BEN,
						Optional.of(AccessLevel.DELETE)),
				arguments("a user entry admin", rule(userEntry(BEN, AccessLevel.ADMIN)), BEN,
						Optional.of(AccessLevel.ADMIN)),
				// an ACL entry for each user of the tenant
				arguments("an everyone entry view", rule(everyoneEntry(AccessLevel.VIEW)), CARL,
						Optional.of(AccessLevel.VIEW)),
				// 2 ACL entries: the higher access level applies
				arguments("the user entry is higher than the everyone entry",
						rule(userEntry(BEN, AccessLevel.EDIT), everyoneEntry(AccessLevel.VIEW)), BEN,
						Optional.of(AccessLevel.EDIT)),
				arguments("the everyone entry is higher than the user entry",
						rule(userEntry(BEN, AccessLevel.VIEW), everyoneEntry(AccessLevel.DELETE)), BEN,
						Optional.of(AccessLevel.DELETE)),
				arguments("the everyone entry comes first and the user entry is higher",
						rule(everyoneEntry(AccessLevel.VIEW), userEntry(BEN, AccessLevel.EDIT)), BEN,
						Optional.of(AccessLevel.EDIT)),
				// no ACL entry for the user
				arguments("an entry for another user only", rule(userEntry(BEN, AccessLevel.EDIT)), CARL,
						Optional.empty()),
				arguments("no ACL entry at all", rule(), BEN, Optional.empty()));
	}

	/**
	 * @param description the case of the table
	 * @param rule        the owner and the ACL entries of a resource that {@value #ANNA} owns
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("tenantAdminCases")
	void levelOfGivesAdminWhenTheLoginOfTheUserHasTheAdminRoleInTheSelfHostMode(String description, AccessRule rule) {
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(access.levelOf(CARL, rule)).as(description).contains(AccessLevel.ADMIN);
	}

	/**
	 * @param description the case of the table
	 * @param rule        the owner and the ACL entries of a resource that {@value #ANNA} owns
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("tenantAdminCases")
	void requireGivesAdminWhenTheLoginOfTheUserHasTheAdminRoleAndTheOperationNeedsAdmin(String description,
			AccessRule rule) {
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(access.require(CARL, rule, AccessLevel.ADMIN)).as(description).contains(AccessLevel.ADMIN);
	}

	/** The 2 stored senders that do not pass the rule "tenant admin" any more: locked, and without the role. */
	static Stream<StoredSender> sendersWhoLostTheRule() {
		return Stream.of(new StoredSender(true, Set.of(Roles.ADMIN)), new StoredSender(false, Set.of(Roles.MEMBER)));
	}

	@ParameterizedTest
	@MethodSource("sendersWhoLostTheRule")
	void requireGivesTheLevelOfTheOwnerAndTheEntriesWhenTheStoredSenderLostTheRuleAndTheOperationNeedsAdmin(
			StoredSender stored) {
		ResourceAccess lost = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, userId -> Optional.of(stored));
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(lost.require(CARL, rule(), AccessLevel.ADMIN)).as("no ACL entry").isEmpty();
		assertThat(lost.require(CARL, rule(userEntry(CARL, AccessLevel.ADMIN)), AccessLevel.ADMIN)).as("an entry admin")
			.contains(AccessLevel.ADMIN);
		assertThat(lost.require(CARL, new AccessRule(CARL, List.of()), AccessLevel.ADMIN)).as("the owner")
			.contains(AccessLevel.ADMIN);
		AccessRule view = rule(everyoneEntry(AccessLevel.VIEW));
		assertThatThrownBy(() -> lost.require(CARL, view, AccessLevel.ADMIN)).as("an entry view for each user")
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	@ParameterizedTest
	@MethodSource("sendersWhoLostTheRule")
	void accessConditionNamesTheOwnerAndTheEntriesWhenTheStoredSenderLostTheRuleAndTheWriteNeedsAdmin(
			StoredSender stored) {
		ResourceAccess lost = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, userId -> Optional.of(stored));
		Document conditionWithoutTheRole = lost.accessCondition(CARL, AccessLevel.ADMIN).getCriteriaObject();
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(lost.accessCondition(CARL, AccessLevel.ADMIN).getCriteriaObject()).isNotEmpty()
			.isEqualTo(conditionWithoutTheRole);
	}

	@Test
	void accessConditionMatchesEachResourceWhenTheStoredSenderIsAnAdminAndTheWriteNeedsAdmin() {
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(access.accessCondition(CARL, AccessLevel.ADMIN).getCriteriaObject()).isEmpty();
	}

	@Test
	void requireAndAccessConditionThrowUnknownSenderExceptionWhenTheSenderIsDeletedAndTheOperationNeedsAdmin() {
		ResourceAccess deleted = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, NO_USER_IS_STORED);
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> deleted.require(CARL, rule(), AccessLevel.ADMIN))
			.isExactlyInstanceOf(UnknownSenderException.class);
		assertThatThrownBy(() -> deleted.accessCondition(CARL, AccessLevel.ADMIN))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	/** An operation that keeps, deletes or sends something asks for the stored sender separately. */
	@ParameterizedTest
	@EnumSource(value = AccessLevel.class, names = "ADMIN", mode = EnumSource.Mode.EXCLUDE)
	void requireAndAccessConditionReadNoStoredSenderWhenTheOperationNeedsLessThanAdmin(AccessLevel needed) {
		ResourceAccess withoutARead = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, NO_READ);
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(withoutARead.require(CARL, rule(), needed)).contains(AccessLevel.ADMIN);
		assertThat(withoutARead.accessCondition(CARL, needed).getCriteriaObject()).isEmpty();
	}

	@Test
	void requireAndAccessConditionReadNoStoredSenderWhenTheModeIsCloudAndTheOperationNeedsAdmin() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, NO_READ);
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(cloud.require(CARL, rule(), AccessLevel.ADMIN)).isEmpty();
		assertThat(cloud.accessCondition(CARL, AccessLevel.ADMIN).getCriteriaObject()).isNotEmpty();
	}

	/**
	 * The resources of the tenant admin {@value #CARL}, who owns none of them: no ACL entry, an ACL entry for another
	 * OpenCelium user only, and an ACL entry for the tenant admin or for each OpenCelium user below Admin.
	 */
	static Stream<Arguments> tenantAdminCases() {
		return Stream.of(arguments("no ACL entry", rule()),
				arguments("an entry for another user only", rule(userEntry(BEN, AccessLevel.EDIT))),
				arguments("a lower user entry view", rule(userEntry(CARL, AccessLevel.VIEW))),
				arguments("a lower everyone entry delete", rule(everyoneEntry(AccessLevel.DELETE))));
	}

	/**
	 * The rule "tenant admin" gives Admin only to the OpenCelium user of the login: the tenant admin {@value #CARL} sends
	 * the request, and the access control asks for the access level of {@value #BEN} on a resource without an ACL entry.
	 */
	@Test
	void levelOfAndRequireGiveNothingForAnotherUserWhenTheLoginOfTheRequestHasTheAdminRole() {
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(access.levelOf(BEN, rule())).as("the access level of another user").isEmpty();
		assertThat(access.require(BEN, rule(), AccessLevel.VIEW)).as("an operation of another user that needs view")
			.isEmpty();
	}

	/**
	 * The same table as {@link #levelOfGivesTheHighestLevelOfTheOwnerAndTheEntriesOrNothingWhenNoneNamesTheUser}, for
	 * the login of an OpenCelium user without a role.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("levelCases")
	void levelOfGivesTheLevelOfTheOwnerAndTheEntriesWhenTheLoginOfTheUserHasNoRole(String description,
			AccessRule rule, String userId, Optional<AccessLevel> expected) {
		logIn(userId);

		assertThat(access.levelOf(userId, rule)).as(description).isEqualTo(expected);
	}

	/**
	 * The same table as {@link #levelOfGivesTheHighestLevelOfTheOwnerAndTheEntriesOrNothingWhenNoneNamesTheUser}, for
	 * the login of an OpenCelium user with the role {@code ADMIN} in the cloud mode.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("levelCases")
	void levelOfGivesTheLevelOfTheOwnerAndTheEntriesWhenTheLoginHasTheAdminRoleInTheCloudMode(String description,
			AccessRule rule, String userId, Optional<AccessLevel> expected) {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, EACH_USER_IS_STORED);
		logIn(userId, ADMIN_AUTHORITY);

		assertThat(cloud.levelOf(userId, rule)).as(description).isEqualTo(expected);
	}

	@Test
	void requireGivesNothingWhenTheLoginHasTheAdminRoleInTheCloudModeAndNoEntryNamesTheUser() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, EACH_USER_IS_STORED);
		logIn(CARL, ADMIN_AUTHORITY);

		assertThat(cloud.require(CARL, rule(), AccessLevel.VIEW)).as("an operation that needs view").isEmpty();
		assertThat(cloud.require(CARL, rule(), AccessLevel.ADMIN)).as("an operation that needs admin").isEmpty();
	}

	/**
	 * The rule of a resource that only its OpenCelium user changes, for example the icon of an OpenCelium user: the
	 * OpenCelium user who sends the request passes for its own resource.
	 */
	@Test
	void requireSelfPassesWhenTheSenderIsTheUserOfTheResource() {
		logIn(ANNA);

		assertThatCode(() -> access.requireSelf(ANNA, ANNA)).doesNotThrowAnyException();
	}

	@Test
	void requireSelfThrowsAccessDeniedWithoutAKeyWhenTheSenderIsAnotherUser() {
		logIn(BEN);

		assertThatThrownBy(() -> access.requireSelf(BEN, ANNA)).isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.as("an exception that the access-denied handler answers with 403")
			.isInstanceOf(AccessDeniedException.class)
			.asInstanceOf(type(ResourceAccessDeniedException.class))
			.extracting(ResourceAccessDeniedException::keys)
			.as("the keys of the refused resources")
			.isEqualTo(List.of());
	}

	/** The rule "tenant admin" does not apply: the tenant admin does not change the resource of another user. */
	@Test
	void requireSelfThrowsAccessDeniedWhenTheLoginOfTheSenderHasTheAdminRoleInTheSelfHostMode() {
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> access.requireSelf(CARL, ANNA))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	@Test
	void requireStoredSenderThrowsUnknownSenderExceptionWhenTheTenantHasNoStoredUserWithTheUserId() {
		StoredSender ben = new StoredSender(false, Set.of(Roles.MEMBER));
		ResourceAccess onlyBenIsStored = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> BEN.equals(userId) ? Optional.of(ben) : Optional.empty());
		logIn(ANNA, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> onlyBenIsStored.requireStoredSender(ANNA))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	@Test
	void requireStoredSenderPassesWhenTheTenantHoldsTheSender() {
		logIn(ANNA);

		assertThatCode(() -> access.requireStoredSender(ANNA)).doesNotThrowAnyException();
	}

	@Test
	void requireStoredSenderPassesWhenTheStoredSenderIsLockedAndHasNoRole() {
		ResourceAccess eachUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(true, Set.of())));
		logIn(ANNA);

		assertThatCode(() -> eachUserIsLocked.requireStoredSender(ANNA)).doesNotThrowAnyException();
	}

	@Test
	void requireStoredSenderPassesWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, userId -> {
			throw new AssertionError("The cloud mode reads no stored sender.");
		});
		logIn(ANNA);

		assertThatCode(() -> cloud.requireStoredSender(ANNA)).doesNotThrowAnyException();
	}

	@ParameterizedTest(name = "the authorities of the login: {0}")
	@ValueSource(strings = { ADMIN_AUTHORITY, "ROLE_MEMBER" })
	void requireConfirmedSenderThrowsUnknownSenderExceptionWhenTheTenantHasNoStoredUserWithTheUserId(
			String authority) {
		StoredSender ben = new StoredSender(false, Set.of(Roles.ADMIN));
		ResourceAccess onlyBenIsStored = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> BEN.equals(userId) ? Optional.of(ben) : Optional.empty());
		logIn(CARL, authority);

		assertThatThrownBy(() -> onlyBenIsStored.requireConfirmedSender(CARL))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	@ParameterizedTest
	@MethodSource("sendersWhoLostTheRule")
	void requireConfirmedSenderThrowsAccessDeniedWithoutAKeyWhenOnlyTheLoginPassesTheRuleTenantAdmin(
			StoredSender stored) {
		ResourceAccess lost = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, userId -> Optional.of(stored));
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> lost.requireConfirmedSender(CARL))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.asInstanceOf(type(ResourceAccessDeniedException.class))
			.extracting(ResourceAccessDeniedException::keys)
			.as("the keys of the refused resources")
			.isEqualTo(List.of());
	}

	@Test
	void requireConfirmedSenderPassesWhenTheLoginAndTheStoredSenderPassTheRuleTenantAdmin() {
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatCode(() -> access.requireConfirmedSender(CARL)).doesNotThrowAnyException();
	}

	/** The access level of this sender comes from an ACL entry, which a lock does not remove. */
	@Test
	void requireConfirmedSenderPassesWhenTheLoginHasNoAdminRoleAndTheStoredSenderIsLockedAndHasNoRole() {
		ResourceAccess eachUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(true, Set.of())));
		logIn(BEN, "ROLE_MEMBER");

		assertThatCode(() -> eachUserIsLocked.requireConfirmedSender(BEN)).doesNotThrowAnyException();
	}

	@Test
	void requireConfirmedSenderPassesWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, NO_READ);
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatCode(() -> cloud.requireConfirmedSender(CARL)).doesNotThrowAnyException();
	}

	@Test
	void requireConfirmedSenderPassesWhenTheSenderIsTheOwnerAndOnlyItsLoginPassesTheRuleTenantAdmin() {
		ResourceAccess eachUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(true, Set.of())));
		logIn(ANNA, ADMIN_AUTHORITY);

		assertThatCode(() -> eachUserIsLocked.requireConfirmedSender(ANNA, rule())).doesNotThrowAnyException();
	}

	@Test
	void requireConfirmedSenderThrowsUnknownSenderExceptionWhenTheOwnerWasDeleted() {
		ResourceAccess noUserIsStored = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, NO_USER_IS_STORED);
		logIn(ANNA);

		assertThatThrownBy(() -> noUserIsStored.requireConfirmedSender(ANNA, rule()))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	@ParameterizedTest
	@MethodSource("sendersWhoLostTheRule")
	void requireConfirmedSenderThrowsAccessDeniedWhenTheSenderIsNotTheOwnerAndOnlyItsLoginPassesTheRuleTenantAdmin(
			StoredSender stored) {
		ResourceAccess lost = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, userId -> Optional.of(stored));
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> lost.requireConfirmedSender(CARL, rule(userEntry(CARL, AccessLevel.EXECUTE))))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	@ParameterizedTest(name = "the sender is {0}")
	@ValueSource(strings = { ANNA, BEN })
	void requireActiveSenderThrowsAccessDeniedWithoutAKeyWhenTheOwnerOrAnotherSenderIsLocked(String sender) {
		ResourceAccess eachUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(true, Set.of(Roles.MEMBER))));
		logIn(sender, "ROLE_MEMBER");

		assertThatThrownBy(() -> eachUserIsLocked.requireActiveSender(sender, rule(userEntry(BEN, AccessLevel.EDIT))))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.asInstanceOf(type(ResourceAccessDeniedException.class))
			.extracting(ResourceAccessDeniedException::keys)
			.as("the keys of the refused resources")
			.isEqualTo(List.of());
	}

	/** A deleted sender also counts as locked, but it needs the answer to an invalid token. */
	@ParameterizedTest(name = "the sender is {0}")
	@ValueSource(strings = { ANNA, BEN })
	void requireActiveSenderThrowsUnknownSenderExceptionWhenTheOwnerOrAnotherSenderWasDeleted(String sender) {
		ResourceAccess noUserIsStored = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, NO_USER_IS_STORED);
		logIn(sender, "ROLE_MEMBER");

		assertThatThrownBy(() -> noUserIsStored.requireActiveSender(sender, rule(userEntry(BEN, AccessLevel.EDIT))))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	@ParameterizedTest
	@MethodSource("sendersWhoLostTheRule")
	void requireActiveSenderThrowsAccessDeniedWhenTheSenderIsNotTheOwnerAndOnlyItsLoginPassesTheRuleTenantAdmin(
			StoredSender stored) {
		ResourceAccess lost = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, userId -> Optional.of(stored));
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> lost.requireActiveSender(CARL, rule(userEntry(CARL, AccessLevel.EDIT))))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class);
	}

	@ParameterizedTest(name = "the sender is {0}")
	@ValueSource(strings = { ANNA, BEN })
	void requireActiveSenderPassesWhenTheOwnerOrAnotherSenderIsNotLocked(String sender) {
		ResourceAccess noUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(false, Set.of(Roles.MEMBER))));
		logIn(sender, "ROLE_MEMBER");

		assertThatCode(() -> noUserIsLocked.requireActiveSender(sender, rule(userEntry(BEN, AccessLevel.EDIT))))
			.doesNotThrowAnyException();
	}

	@Test
	void requireActiveSenderPassesWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, NO_READ);
		logIn(BEN, "ROLE_MEMBER");

		assertThatCode(() -> cloud.requireActiveSender(BEN, rule(userEntry(BEN, AccessLevel.EDIT))))
			.doesNotThrowAnyException();
	}

	@Test
	void requireUnlockedSenderThrowsAccessDeniedWithoutAKeyWhenTheSenderIsLocked() {
		ResourceAccess eachUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(true, Set.of(Roles.ADMIN))));
		logIn(BEN, ADMIN_AUTHORITY);

		assertThatThrownBy(() -> eachUserIsLocked.requireUnlockedSender(BEN))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.asInstanceOf(type(ResourceAccessDeniedException.class))
			.extracting(ResourceAccessDeniedException::keys)
			.as("the keys of the refused resources")
			.isEqualTo(List.of());
	}

	@Test
	void requireUnlockedSenderThrowsUnknownSenderExceptionWhenTheSenderWasDeleted() {
		ResourceAccess noUserIsStored = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, NO_USER_IS_STORED);
		logIn(BEN, "ROLE_MEMBER");

		assertThatThrownBy(() -> noUserIsStored.requireUnlockedSender(BEN))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	@Test
	void requireUnlockedSenderPassesWhenTheSenderIsNotLockedAndOnlyItsLoginHasTheRoleAdmin() {
		ResourceAccess noUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(false, Set.of(Roles.MEMBER))));
		logIn(BEN, ADMIN_AUTHORITY);

		assertThatCode(() -> noUserIsLocked.requireUnlockedSender(BEN)).doesNotThrowAnyException();
	}

	@Test
	void requireUnlockedSenderPassesWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, NO_READ);
		logIn(BEN, "ROLE_MEMBER");

		assertThatCode(() -> cloud.requireUnlockedSender(BEN)).doesNotThrowAnyException();
	}

	@ParameterizedTest
	@MethodSource("ownersOfAList")
	void requireActiveSenderForOwnersThrowsAccessDeniedWithoutAKeyWhenTheSenderIsLocked(List<String> owners) {
		ResourceAccess eachUserIsLocked = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(true, Set.of(Roles.MEMBER))));
		logIn(CARL, "ROLE_MEMBER");

		assertThatThrownBy(() -> eachUserIsLocked.requireActiveSenderForOwners(CARL, owners))
			.isExactlyInstanceOf(ResourceAccessDeniedException.class)
			.asInstanceOf(type(ResourceAccessDeniedException.class))
			.extracting(ResourceAccessDeniedException::keys)
			.as("the keys of the refused resources")
			.isEqualTo(List.of());
	}

	@ParameterizedTest
	@MethodSource("ownersOfAList")
	void requireActiveSenderForOwnersThrowsUnknownSenderExceptionWhenTheSenderWasDeleted(List<String> owners) {
		ResourceAccess noUserIsStored = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, NO_USER_IS_STORED);
		logIn(CARL, "ROLE_MEMBER");

		assertThatThrownBy(() -> noUserIsStored.requireActiveSenderForOwners(CARL, owners))
			.isExactlyInstanceOf(UnknownSenderException.class);
	}

	/** Only the resources of the sender, only the ones of others, and both, in the 2 orders. */
	static Stream<List<String>> ownersOfAList() {
		return Stream.of(List.of(CARL), List.of(ANNA), List.of(CARL, ANNA), List.of(ANNA, CARL));
	}

	/** 1 resource of another owner is sufficient, at each place of the list. */
	@Test
	void requireActiveSenderForOwnersThrowsAccessDeniedOnlyWithAnotherOwnerWhenOnlyTheLoginHasTheRoleAdmin() {
		ResourceAccess lost = ResourceAccessFixture.of(DeploymentMode.SELF_HOST,
				userId -> Optional.of(new StoredSender(false, Set.of(Roles.MEMBER))));
		logIn(CARL, ADMIN_AUTHORITY);

		assertThatCode(() -> lost.requireActiveSenderForOwners(CARL, List.of(CARL, CARL))).doesNotThrowAnyException();
		for (List<String> owners : List.of(List.of(CARL, ANNA), List.of(ANNA, CARL))) {
			assertThatThrownBy(() -> lost.requireActiveSenderForOwners(CARL, owners)).as("the owners %s", owners)
				.isExactlyInstanceOf(ResourceAccessDeniedException.class);
		}
	}

	@Test
	void requireActiveSenderForOwnersPassesWithoutAReadOfTheStoredSenderWhenTheModeIsCloud() {
		ResourceAccess cloud = ResourceAccessFixture.of(DeploymentMode.CLOUD, NO_READ);
		logIn(CARL, "ROLE_MEMBER");

		assertThatCode(() -> cloud.requireActiveSenderForOwners(CARL, List.of(CARL, ANNA))).doesNotThrowAnyException();
	}

	/** Puts the authenticated login of the OpenCelium user, with the authorities, into the security context. */
	private static void logIn(String userId, String... authorities) {
		SecurityContextHolder.getContext()
			.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId, null,
					Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
	}

	/** The access rule of a resource that {@value #ANNA} owns, with the ACL entries in their order. */
	private static AccessRule rule(AclEntry... entries) {
		return new AccessRule(ANNA, List.of(entries));
	}

	private static AclEntry userEntry(String userId, AccessLevel level) {
		return new AclEntry(new AclSubject.User(userId), level);
	}

	private static AclEntry everyoneEntry(AccessLevel level) {
		return new AclEntry(new AclSubject.Everyone(), level);
	}

}
