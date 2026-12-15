package io.opencelium.core.connector.store;

import java.util.List;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The access rule of a stored connector has the owner and each stored ACL entry, so that an entry gives the access that
 * it names. A connector without an entry gives access to its owner only. A stored entry that the mapping cannot read is
 * refused with a text that names no stored value, and no entry is ignored.
 */
class ConnectorAclMappingTest {

	private static final String OWNER = "user-anna";

	private static final String BEN = "user-ben";

	/** A stored value that the text of a refusal must not show. */
	private static final String MARKER = "stored-marker-5c1e";

	@Test
	void toRuleGivesTheOwnerOnlyWhenTheConnectorHasNoEntry() {
		AccessRule rule = ConnectorAclMapping.toRule(OWNER, List.of());

		assertThat(rule).isEqualTo(new AccessRule(OWNER, List.of()));
		assertThat(rule.levelOf(BEN)).as("the access level of another user").isEmpty();
	}

	@Test
	void toRuleGivesTheAccessLevelOfEachEntryWhenTheListHasAUserEntryAndAnEveryoneEntry() {
		AccessRule rule = ConnectorAclMapping.toRule(OWNER,
				List.of(new Document("kind", "user").append("userId", BEN).append("level", "edit"),
						new Document("kind", "everyone").append("level", "view")));

		assertThat(rule.entries()).containsExactly(new AclEntry(new AclSubject.User(BEN), AccessLevel.EDIT),
				new AclEntry(new AclSubject.Everyone(), AccessLevel.VIEW));
		assertThat(rule.levelOf(BEN)).as("the access level of the user of the entry").contains(AccessLevel.EDIT);
		assertThat(rule.levelOf("user-carl")).as("the access level of each other user").contains(AccessLevel.VIEW);
	}

	static Stream<Arguments> unreadableEntries() {
		return Stream.of(
				arguments("an unknown subject kind",
						new Document("kind", MARKER).append("userId", BEN).append("level", "view")),
				arguments("a subject kind that is no text", new Document("kind", 7).append("level", "view")),
				arguments("a user entry without a user ID", new Document("kind", "user").append("level", "view")),
				arguments("an unknown access level",
						new Document("kind", "user").append("userId", BEN).append("level", MARKER)),
				arguments("the name of a level constant in place of its text",
						new Document("kind", "user").append("userId", BEN).append("level", "VIEW")),
				arguments("an entry without an access level", new Document("kind", "everyone")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unreadableEntries")
	void toRuleThrowsIllegalStateWithoutAStoredValueInItsTextWhenAStoredEntryIsUnreadable(String description,
			Document entry) {
		assertThatThrownBy(() -> ConnectorAclMapping.toRule(OWNER, List.of(entry)))
			.isExactlyInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining(MARKER)
			.hasMessageNotContaining(BEN);
	}

}
