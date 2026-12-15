package io.opencelium.core.authz;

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
 * The mapping reads the owner and the ACL entries of a resource from the fields {@code owner} and {@code acl} of its
 * document. An entry holds the subject kind {@code user} or {@code everyone}, the user ID for {@code user}, and the
 * access level as a fixed text in lower case. A document without the list has no entry. A stored entry that the mapping
 * cannot read is refused with a text that names no stored value, and no entry is ignored.
 * <p>
 * The build of a new list sets or removes the entry of 1 subject and keeps each other entry exactly as stored, in its
 * place: the entry of the subject keeps its place, a new entry comes at the end, and a second stored entry of the
 * subject is left out.
 */
class StoredAclMappingTest {

	private static final String OWNER = "user-anna";

	private static final String BEN = "user-ben";

	private static final String CARL = "user-carl";

	/** A stored value that the text of a refusal must not show. */
	private static final String MARKER = "stored-marker-7f3a";

	@Test
	void toRuleGivesTheOwnerAndTheEntriesInTheirStoredOrderWhenTheListHasAUserEntryAndAnEveryoneEntry() {
		Document fields = new Document("owner", OWNER).append("acl",
				List.of(new Document("kind", "everyone").append("level", "view"), userEntry(BEN, "edit")));

		AccessRule rule = StoredAclMapping.toRule(fields);

		assertThat(rule).isEqualTo(new AccessRule(OWNER,
				List.of(new AclEntry(new AclSubject.Everyone(), AccessLevel.VIEW),
						new AclEntry(new AclSubject.User(BEN), AccessLevel.EDIT))));
		assertThat(rule.levelOf(BEN)).as("the access level of the user of the entry").contains(AccessLevel.EDIT);
		assertThat(rule.levelOf(CARL)).as("the access level of each other user").contains(AccessLevel.VIEW);
	}

	@Test
	void toRuleGivesTheOwnerOnlyWhenTheDocumentHasNoList() {
		AccessRule rule = StoredAclMapping.toRule(new Document("owner", OWNER));

		assertThat(rule).isEqualTo(new AccessRule(OWNER, List.of()));
		assertThat(rule.levelOf(BEN)).as("the access level of another user").isEmpty();
	}

	static Stream<Arguments> storedLevels() {
		return Stream.of(arguments("view", AccessLevel.VIEW), arguments("execute", AccessLevel.EXECUTE),
				arguments("edit", AccessLevel.EDIT), arguments("delete", AccessLevel.DELETE),
				arguments("admin", AccessLevel.ADMIN));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("storedLevels")
	void toRuleGivesTheAccessLevelWhenTheStoredTextIsItsFixedText(String stored, AccessLevel expected) {
		AccessRule rule = StoredAclMapping.toRule(OWNER, List.of(userEntry(BEN, stored)));

		assertThat(rule.entries()).extracting(AclEntry::level).containsExactly(expected);
	}

	static Stream<Arguments> unreadableEntries() {
		return Stream.of(
				arguments("an unknown subject kind",
						new Document("kind", MARKER).append("userId", BEN).append("level", "view")),
				arguments("a subject kind that is no text", new Document("kind", 7).append("level", "view")),
				arguments("a user entry without a user ID", new Document("kind", "user").append("level", "view")),
				arguments("a user ID that is no text",
						new Document("kind", "user").append("userId", 42).append("level", "view")),
				arguments("an unknown access level", userEntry(BEN, MARKER)),
				arguments("the name of a level constant in place of its text", userEntry(BEN, "VIEW")),
				arguments("an entry without an access level", new Document("kind", "everyone")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unreadableEntries")
	void toRuleThrowsIllegalStateWithoutAStoredValueInItsTextWhenAStoredEntryIsUnreadable(String description,
			Document entry) {
		Document fields = new Document("owner", OWNER).append("acl", List.of(entry));

		assertThatThrownBy(() -> StoredAclMapping.toRule(fields)).as(description)
			.isExactlyInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining(MARKER)
			.hasMessageNotContaining(BEN);
	}

	@Test
	void withEntryAddsTheEntryAtTheEndAndKeepsEachOtherEntryWhenTheUserHasNoEntry() {
		Document other = userEntry(CARL, "view").append("extra", MARKER);
		List<Document> stored = List.of(other, everyoneEntry("view"));

		List<Document> entries = StoredAclMapping.withEntry(stored, new AclSubject.User(BEN), AccessLevel.EDIT);

		assertThat(entries).containsExactly(other, everyoneEntry("view"), userEntry(BEN, "edit"));
		assertThat(stored).as("the stored list").hasSize(2);
	}

	@Test
	void withEntryChangesTheLevelInPlaceAndLeavesOutASecondEntryWhenTheUserHasEntries() {
		List<Document> stored = List.of(userEntry(BEN, "view"), userEntry(CARL, "edit"), userEntry(BEN, "admin"));

		List<Document> entries = StoredAclMapping.withEntry(stored, new AclSubject.User(BEN), AccessLevel.DELETE);

		assertThat(entries).containsExactly(userEntry(BEN, "delete"), userEntry(CARL, "edit"));
	}

	@Test
	void withEntryChangesTheEveryoneEntryInPlaceAndKeepsTheUserEntriesWhenTheSubjectIsEveryone() {
		List<Document> stored = List.of(userEntry(BEN, "view"), everyoneEntry("view"), userEntry(CARL, "edit"));

		List<Document> entries = StoredAclMapping.withEntry(stored, new AclSubject.Everyone(), AccessLevel.EDIT);

		assertThat(entries).containsExactly(userEntry(BEN, "view"), everyoneEntry("edit"), userEntry(CARL, "edit"));
	}

	@Test
	void withoutEntryRemovesEachEntryOfTheUserAndKeepsEachOtherEntry() {
		List<Document> stored = List.of(userEntry(BEN, "view"), everyoneEntry("view"), userEntry(BEN, "edit"),
				userEntry(CARL, "edit"));

		List<Document> entries = StoredAclMapping.withoutEntry(stored, new AclSubject.User(BEN));

		assertThat(entries).containsExactly(everyoneEntry("view"), userEntry(CARL, "edit"));
	}

	@Test
	void withoutEntryRemovesOnlyTheEveryoneEntryWhenTheSubjectIsEveryone() {
		List<Document> stored = List.of(userEntry(BEN, "view"), everyoneEntry("view"));

		List<Document> entries = StoredAclMapping.withoutEntry(stored, new AclSubject.Everyone());

		assertThat(entries).containsExactly(userEntry(BEN, "view"));
	}

	private static Document userEntry(String userId, String level) {
		return new Document("kind", "user").append("userId", userId).append("level", level);
	}

	private static Document everyoneEntry(String level) {
		return new Document("kind", "everyone").append("level", level);
	}

}
