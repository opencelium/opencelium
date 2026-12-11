package io.opencelium.core.authz;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.AccessDeniedException;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

/**
 * The access control gives the access level of the OpenCelium user who sends a request when it contains the access
 * level that the operation needs. Without an access level it gives nothing, so that the feature answers as for an
 * unknown key. An access level that is too low gets the access-denied exception, which the access-denied handler
 * answers with the status code 403: the access levels View, Edit and Delete for an operation that needs Admin, such
 * as the read of the ACL entries. The refusal of a request on 1 resource names no key.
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

	private static AclEntry userEntry(String userId, AccessLevel level) {
		return new AclEntry(new AclSubject.User(userId), level);
	}

}
