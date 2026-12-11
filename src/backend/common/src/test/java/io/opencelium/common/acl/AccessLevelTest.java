package io.opencelium.common.acl;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The model holds 5 access levels in the order View, Execute, Edit, Delete, Admin. Each access level contains itself
 * and each lower access level, and no higher one. Thus only Admin contains Admin, and View, Edit and Delete do not.
 */
class AccessLevelTest {

	/** The order of the access levels, from the lowest to the highest. */
	private static final List<AccessLevel> ORDER = List.of(AccessLevel.VIEW, AccessLevel.EXECUTE, AccessLevel.EDIT,
			AccessLevel.DELETE, AccessLevel.ADMIN);

	@Test
	void containsGivesTrueWhenTheOtherLevelIsTheSameOrLowerInTheOrderViewExecuteEditDeleteAdmin() {
		assertEquals(ORDER, List.of(AccessLevel.values()), "the 5 access levels in their order");
		for (int level = 0; level < ORDER.size(); level++) {
			for (int other = 0; other <= level; other++) {
				assertTrue(ORDER.get(level).contains(ORDER.get(other)),
						ORDER.get(level) + " contains " + ORDER.get(other));
			}
		}
	}

	@Test
	void containsGivesFalseWhenTheOtherLevelIsHigherInTheOrder() {
		for (int level = 0; level < ORDER.size(); level++) {
			for (int other = level + 1; other < ORDER.size(); other++) {
				assertFalse(ORDER.get(level).contains(ORDER.get(other)),
						ORDER.get(level) + " does not contain " + ORDER.get(other));
			}
		}
	}

	@Test
	void containsGivesFalseWhenViewEditOrDeleteMeetsAnOperationThatNeedsAdmin() {
		assertFalse(AccessLevel.VIEW.contains(AccessLevel.ADMIN), "view");
		assertFalse(AccessLevel.EDIT.contains(AccessLevel.ADMIN), "edit");
		assertFalse(AccessLevel.DELETE.contains(AccessLevel.ADMIN), "delete");
		assertTrue(AccessLevel.ADMIN.contains(AccessLevel.ADMIN), "admin");
	}

}
