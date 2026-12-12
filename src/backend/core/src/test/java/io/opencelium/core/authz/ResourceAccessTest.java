package io.opencelium.core.authz;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.access.AccessDeniedException;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;

import static org.assertj.core.api.Assertions.assertThat;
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
 */
class ResourceAccessTest {

	private static final String ANNA = "user-anna";

	private static final String BEN = "user-ben";

	private static final String CARL = "user-carl";

	private final ResourceAccess access = new ResourceAccess();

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
