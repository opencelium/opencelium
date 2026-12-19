package io.opencelium.core.auth.rolemap;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The roles of a person from its groups and the role map: the person gets the role of each item whose group is a group
 * of the person, and 2 groups with different roles give the 2 roles. A person without a mapped group, also a person
 * without a group, gets only the role {@code MEMBER}. Each group of the person that the role map does not name gives
 * no role. The caller gives the comparison of 2 groups: the OIDC login compares 2 texts exactly, and the LDAP login
 * compares 2 DNs.
 * <p>
 * The role map of the cases maps the group {@code admins} to {@code ADMIN} and the group {@code staff} to
 * {@code MEMBER}.
 */
class RoleMapTest {

	private static final RoleMap ROLE_MAP = new RoleMap(
			List.of(new RoleMap.Item("admins", "ADMIN"), new RoleMap.Item("staff", "MEMBER")));

	@Test
	void rolesOfGivesTheTwoRolesWhenThePersonHasTwoMappedGroupsWithDifferentRoles() {
		assertThat(ROLE_MAP.rolesOf(List.of("admins", "staff"), String::equals)).containsExactlyInAnyOrder("ADMIN",
				"MEMBER");
	}

	@Test
	void rolesOfGivesOnlyTheRoleOfTheMappedGroupWhenThePersonHasOneMappedGroupAndAnotherGroup() {
		assertThat(ROLE_MAP.rolesOf(List.of("contractors", "admins"), String::equals)).containsExactly("ADMIN");
	}

	@Test
	void rolesOfGivesTheRoleOnceWhenTwoMappedGroupsHaveTheSameRole() {
		RoleMap twoAdminGroups = new RoleMap(
				List.of(new RoleMap.Item("admins", "ADMIN"), new RoleMap.Item("operators", "ADMIN")));

		assertThat(twoAdminGroups.rolesOf(List.of("admins", "operators"), String::equals)).containsExactly("ADMIN");
	}

	@Test
	void rolesOfGivesOnlyMemberWhenNoGroupOfThePersonIsMapped() {
		assertThat(ROLE_MAP.rolesOf(List.of("contractors", "visitors"), String::equals)).containsExactly("MEMBER");
	}

	@Test
	void rolesOfGivesOnlyMemberWhenThePersonHasNoGroup() {
		assertThat(ROLE_MAP.rolesOf(List.of(), String::equals)).containsExactly("MEMBER");
	}

	@Test
	void rolesOfComparesTheGroupsWithTheComparisonOfTheCaller() {
		assertThat(ROLE_MAP.rolesOf(List.of("Admins"), String::equals)).as("an exact comparison")
			.containsExactly("MEMBER");
		assertThat(ROLE_MAP.rolesOf(List.of("Admins"), String::equalsIgnoreCase))
			.as("a comparison without a difference between upper case and lower case")
			.containsExactly("ADMIN");
	}

	@Test
	void rolesOfGivesTheRolesOfTheItemsOfAGroupWhenTheRoleMapNamesTheGroupTwice() {
		RoleMap twice = new RoleMap(List.of(new RoleMap.Item("admins", "ADMIN"), new RoleMap.Item("admins", "MEMBER")));

		Set<String> roles = twice.rolesOf(List.of("admins"), String::equals);

		assertThat(roles).containsExactlyInAnyOrder("ADMIN", "MEMBER");
	}

}
