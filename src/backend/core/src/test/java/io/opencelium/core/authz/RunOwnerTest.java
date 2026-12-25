package io.opencelium.core.authz;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A run uses the access levels of the owner of the workflow, here {@value #ANNA}, on a connector of another OpenCelium
 * user, here {@value #BEN}.
 * <ul>
 * <li>The owner counts as locked when the database holds it as locked. It also counts as locked when the database holds
 * no such OpenCelium user: the contract of the stored senders gives nothing for a deleted OpenCelium user and for one with
 * a delete mark.</li>
 * <li>The access level is the highest one from the owner and the ACL entries of the resource. The stored role
 * {@code ADMIN} gives admin on each resource.</li>
 * <li>The login of the request gives nothing: not the role {@code ADMIN} in the session JWT of the owner that lost the
 * role in the database, and not the role of another OpenCelium user who starts the run.</li>
 * <li>In the cloud mode, core does not know a lock, also for an owner that the database does not hold, and the role
 * {@code ADMIN} gives no access level.</li>
 * </ul>
 * The stored senders are a fake of the contract that holds 1 OpenCelium user or none.
 */
class RunOwnerTest {

	private static final String ANNA = "user-anna";

	private static final String BEN = "user-ben";

	private static final String CARL = "user-carl";

	/** The authority that the authentication gives an OpenCelium user with the role {@code ADMIN}. */
	private static final String ADMIN_AUTHORITY = "ROLE_ADMIN";

	private static final StoredSender MEMBER = new StoredSender(false, Set.of(Roles.MEMBER));

	private static final StoredSender ADMIN = new StoredSender(false, Set.of(Roles.ADMIN));

	@AfterEach
	void clearTheLogin() {
		SecurityContextHolder.clearContext();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("lockedOwners")
	void lockedGivesTrueWhenTheDatabaseHoldsTheOwnerAsLockedOrNotAtAll(String description, StoredSenders senders) {
		RunOwner owner = ResourceAccessFixture.of(DeploymentMode.SELF_HOST, senders).readRunOwner(ANNA);

		assertThat(owner.locked()).as(description).isTrue();
	}

	static Stream<Arguments> lockedOwners() {
		return Stream.of(arguments("a locked member", onlyAnna(new StoredSender(true, Set.of(Roles.MEMBER)))),
				arguments("a locked admin", onlyAnna(new StoredSender(true, Set.of(Roles.ADMIN)))),
				arguments("a deleted OpenCelium user", noUser()));
	}

	@Test
	void lockedGivesFalseWhenTheStoredOwnerIsNotLocked() {
		assertThat(selfHostOwner(MEMBER).locked()).as("a member").isFalse();
		assertThat(selfHostOwner(ADMIN).locked()).as("an admin").isFalse();
	}

	/**
	 * @param description the case of the table
	 * @param rule        the owner and the ACL entries of the resource
	 * @param expected    the access level of {@value #ANNA}; empty for no access
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("levelsOfAMember")
	void levelOfGivesTheHighestLevelOfTheOwnerAndTheEntriesWhenTheStoredOwnerIsNoAdmin(String description,
			AccessRule rule, Optional<AccessLevel> expected) {
		assertThat(selfHostOwner(MEMBER).levelOf(rule)).as(description).isEqualTo(expected);
	}

	static Stream<Arguments> levelsOfAMember() {
		return Stream.of(
				arguments("the own resource", new AccessRule(ANNA, List.of()), Optional.of(AccessLevel.ADMIN)),
				arguments("an entry execute", resourceOfBen(userEntry(ANNA, AccessLevel.EXECUTE)),
						Optional.of(AccessLevel.EXECUTE)),
				arguments("an entry view", resourceOfBen(userEntry(ANNA, AccessLevel.VIEW)),
						Optional.of(AccessLevel.VIEW)),
				arguments("an entry view and an entry execute for everyone",
						resourceOfBen(userEntry(ANNA, AccessLevel.VIEW), everyoneEntry(AccessLevel.EXECUTE)),
						Optional.of(AccessLevel.EXECUTE)),
				arguments("an entry for another user only", resourceOfBen(userEntry(CARL, AccessLevel.EXECUTE)),
						Optional.empty()),
				arguments("no entry", resourceOfBen(), Optional.empty()));
	}

	/** The request has no login, as for a start without a sender, so only the database can give the role. */
	@Test
	void levelOfGivesAdminOnEachResourceWhenTheStoredOwnerHasTheRoleAdmin() {
		RunOwner owner = selfHostOwner(ADMIN);

		assertThat(owner.levelOf(resourceOfBen())).as("no entry").contains(AccessLevel.ADMIN);
		assertThat(owner.levelOf(resourceOfBen(userEntry(ANNA, AccessLevel.VIEW)))).as("an entry view")
			.contains(AccessLevel.ADMIN);
	}

	@Test
	void levelOfGivesNothingWhenOnlyTheSessionJwtOfTheOwnerHasTheRoleAdmin() {
		logInAsAdmin(ANNA);

		assertThat(selfHostOwner(MEMBER).levelOf(resourceOfBen())).isEmpty();
	}

	@Test
	void levelOfGivesNothingWhenTheTenantAdminStartsTheWorkflowOfAnOwnerWithoutAccess() {
		logInAsAdmin(CARL);

		assertThat(selfHostOwner(MEMBER).levelOf(resourceOfBen())).isEmpty();
	}

	@Test
	void lockedGivesFalseWhenTheModeIsCloudAndTheStoredOwnerIsLocked() {
		assertThat(cloudOwner(new StoredSender(true, Set.of(Roles.MEMBER))).locked()).isFalse();
	}

	@Test
	void lockedGivesFalseWhenTheModeIsCloudAndTheDatabaseDoesNotHoldTheOwner() {
		RunOwner owner = ResourceAccessFixture.of(DeploymentMode.CLOUD, noUser()).readRunOwner(ANNA);

		assertThat(owner.locked()).isFalse();
	}

	/** The login of the owner has the role too, so neither the database nor the session JWT gives the access. */
	@Test
	void levelOfGivesOnlyTheLevelOfTheOwnerAndTheEntriesWhenTheModeIsCloudAndTheOwnerHasTheRoleAdmin() {
		logInAsAdmin(ANNA);
		RunOwner owner = cloudOwner(ADMIN);

		assertThat(owner.levelOf(resourceOfBen())).as("no entry").isEmpty();
		assertThat(owner.levelOf(resourceOfBen(userEntry(ANNA, AccessLevel.EXECUTE)))).as("an entry execute")
			.contains(AccessLevel.EXECUTE);
		assertThat(owner.levelOf(new AccessRule(ANNA, List.of()))).as("the own resource").contains(AccessLevel.ADMIN);
	}

	private static RunOwner selfHostOwner(StoredSender anna) {
		return ResourceAccessFixture.of(DeploymentMode.SELF_HOST, onlyAnna(anna)).readRunOwner(ANNA);
	}

	private static RunOwner cloudOwner(StoredSender anna) {
		return ResourceAccessFixture.of(DeploymentMode.CLOUD, onlyAnna(anna)).readRunOwner(ANNA);
	}

	private static StoredSenders onlyAnna(StoredSender anna) {
		return userId -> ANNA.equals(userId) ? Optional.of(anna) : Optional.empty();
	}

	private static StoredSenders noUser() {
		return userId -> Optional.empty();
	}

	/** Puts the login of an OpenCelium user whose session JWT has the role {@code ADMIN} into the security context. */
	private static void logInAsAdmin(String userId) {
		SecurityContextHolder.getContext()
			.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId, null,
					List.of(new SimpleGrantedAuthority(ADMIN_AUTHORITY))));
	}

	/** The access rule of a resource that {@value #BEN} owns, with the ACL entries. */
	private static AccessRule resourceOfBen(AclEntry... entries) {
		return new AccessRule(BEN, List.of(entries));
	}

	private static AclEntry userEntry(String userId, AccessLevel level) {
		return new AclEntry(new AclSubject.User(userId), level);
	}

	private static AclEntry everyoneEntry(AccessLevel level) {
		return new AclEntry(new AclSubject.Everyone(), level);
	}

}
