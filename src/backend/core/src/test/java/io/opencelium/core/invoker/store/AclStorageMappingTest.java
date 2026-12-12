package io.opencelium.core.invoker.store;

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
 * The storage mapping reads the owner and the ACL entries of an invoker from the fields {@code owner} and {@code acl}
 * of its document. An entry holds the subject kind {@code user} or {@code everyone}, the user ID for {@code user}, and
 * the access level as a fixed text in lower case. A document without the list has no entry. A stored entry with an
 * unknown subject kind, a user entry without a user ID, and an unknown access level are refused with a text that
 * names no stored value.
 */
class AclStorageMappingTest {

	private static final String OWNER = "user-anna";

	private static final String BEN = "user-ben";

	/** A stored value that the text of a refusal must not show. */
	private static final String MARKER = "stored-marker-7f3a";

	@Test
	void toRuleGivesTheOwnerAndTheEntriesInTheirStoredOrderWhenTheListHasAUserEntryAndAnEveryoneEntry() {
		Document fields = new Document("owner", OWNER).append("acl",
				List.of(new Document("kind", "everyone").append("level", "view"),
						new Document("kind", "user").append("userId", BEN).append("level", "edit")));

		AccessRule rule = AclStorageMapping.toRule(fields);

		assertThat(rule).isEqualTo(new AccessRule(OWNER,
				List.of(new AclEntry(new AclSubject.Everyone(), AccessLevel.VIEW),
						new AclEntry(new AclSubject.User(BEN), AccessLevel.EDIT))));
	}

	@Test
	void toRuleGivesNoEntryWhenTheDocumentHasNoList() {
		AccessRule rule = AclStorageMapping.toRule(new Document("owner", OWNER));

		assertThat(rule).isEqualTo(new AccessRule(OWNER, List.of()));
	}

	static Stream<Arguments> storedLevels() {
		return Stream.of(arguments("view", AccessLevel.VIEW), arguments("execute", AccessLevel.EXECUTE),
				arguments("edit", AccessLevel.EDIT), arguments("delete", AccessLevel.DELETE),
				arguments("admin", AccessLevel.ADMIN));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("storedLevels")
	void toRuleGivesTheAccessLevelWhenTheStoredTextIsItsFixedText(String stored, AccessLevel expected) {
		AccessRule rule = AclStorageMapping.toRule(new Document("owner", OWNER)
			.append("acl", List.of(new Document("kind", "user").append("userId", BEN).append("level", stored))));

		assertThat(rule.entries()).extracting(AclEntry::level).containsExactly(expected);
	}

	static Stream<Arguments> unreadableEntries() {
		return Stream.of(
				arguments("an unknown subject kind",
						new Document("kind", MARKER).append("userId", BEN).append("level", "view")),
				arguments("a user entry without a user ID", new Document("kind", "user").append("level", "view")),
				arguments("an unknown access level",
						new Document("kind", "user").append("userId", BEN).append("level", MARKER)),
				arguments("the name of a level constant in place of its text",
						new Document("kind", "user").append("userId", BEN).append("level", "VIEW")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unreadableEntries")
	void toRuleThrowsIllegalStateWithoutAStoredValueInItsTextWhenAStoredEntryIsUnreadable(String description,
			Document entry) {
		Document fields = new Document("owner", OWNER).append("acl", List.of(entry));

		assertThatThrownBy(() -> AclStorageMapping.toRule(fields)).isExactlyInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining(MARKER)
			.hasMessageNotContaining(BEN);
	}

}
