package io.opencelium.common.acl;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The access level of 1 OpenCelium user is the highest of: Admin for the owner, which no ACL entry changes; the access
 * level of the ACL entry for that user; the access level of the ACL entry for each user of the tenant. Without one of
 * these, the user has no access. The order of the ACL entries in the list does not change the result.
 */
class AccessRuleTest {

	private static final String ANNA = "user-anna";

	private static final String BEN = "user-ben";

	private static final String CARL = "user-carl";

	/**
	 * @param description the case of the table
	 * @param rule        the owner and the ACL entries of the resource
	 * @param userId      the OpenCelium user whose access level the case asks for
	 * @param expected    the access level of the user; empty for no access
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("cases")
	void levelOfGivesTheHighestMatchingLevelOrNothingWhenNoLevelMatches(String description, AccessRule rule,
			String userId, Optional<AccessLevel> expected) {
		assertEquals(expected, rule.levelOf(userId), description);
	}

	static Stream<Arguments> cases() {
		return Stream.of(
				// the owner
				Arguments.of("the owner without an ACL entry", rule(), ANNA, Optional.of(AccessLevel.ADMIN)),
				Arguments.of("the owner with a lower ACL entry for everyone", rule(everyone(AccessLevel.VIEW)), ANNA,
						Optional.of(AccessLevel.ADMIN)),
				// an ACL entry for 1 user
				Arguments.of("a user entry edit", rule(user(BEN, AccessLevel.EDIT)), BEN,
						Optional.of(AccessLevel.EDIT)),
				Arguments.of("a user entry admin", rule(user(BEN, AccessLevel.ADMIN)), BEN,
						Optional.of(AccessLevel.ADMIN)),
				// an ACL entry for each user of the tenant
				Arguments.of("an everyone entry view", rule(everyone(AccessLevel.VIEW)), CARL,
						Optional.of(AccessLevel.VIEW)),
				// 2 ACL entries: the higher access level applies, in each order of the list
				Arguments.of("the user entry is higher than the everyone entry",
						rule(user(BEN, AccessLevel.EDIT), everyone(AccessLevel.VIEW)), BEN,
						Optional.of(AccessLevel.EDIT)),
				Arguments.of("the everyone entry is higher than the user entry",
						rule(user(BEN, AccessLevel.VIEW), everyone(AccessLevel.DELETE)), BEN,
						Optional.of(AccessLevel.DELETE)),
				Arguments.of("the everyone entry comes first and the user entry is higher",
						rule(everyone(AccessLevel.VIEW), user(BEN, AccessLevel.EDIT)), BEN,
						Optional.of(AccessLevel.EDIT)),
				// no ACL entry for the user
				Arguments.of("an entry for another user only", rule(user(BEN, AccessLevel.EDIT)), CARL,
						Optional.empty()),
				Arguments.of("no ACL entry at all", rule(), BEN, Optional.empty()));
	}

	/** The access rule of a resource that {@value #ANNA} owns, with the ACL entries in their order. */
	private static AccessRule rule(AclEntry... entries) {
		return new AccessRule(ANNA, List.of(entries));
	}

	private static AclEntry user(String userId, AccessLevel level) {
		return new AclEntry(new AclSubject.User(userId), level);
	}

	private static AclEntry everyone(AccessLevel level) {
		return new AclEntry(new AclSubject.Everyone(), level);
	}

}
