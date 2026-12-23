package io.opencelium.core.share.move;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The steps that each feature uses for the move of its resources to a new owner. A resource with a free name moves
 * first and keeps its name and its revision number. A resource whose name the new owner has already gets the name with
 * the lowest free number and the next revision number. When another write comes between the read and the write of the
 * move, the move reads the resource again and tries again, up to 10 tries for 1 resource. The ACL entries of the old
 * owner go last.
 * <p>
 * A fake holds the resources in memory with the conditions of the database: a write applies only while the old owner
 * owns the resource, a write with a new name only at the revision number that the move read, and the name keys of 1
 * owner are unique. Another write acts right before the write of the move.
 */
class OwnerMoveTest {

	private static final String OLD_OWNER = "user-b";

	private static final String NEW_OWNER = "user-c";

	private static final NumberedNames NAMES = new NumberedNames(100, OwnerMoveTest::nameKeyOf);

	private final Resources resources = new Resources();

	private final OwnerMove ownerMove = new OwnerMove("ticket", resources, NAMES);

	@Test
	void moveKeepsTheNameAndTheRevisionNumberWhenTheNewOwnerDoesNotHaveTheName() {
		resources.store("b-1", OLD_OWNER, "Desk", 4);

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "Desk", "desk", 4));
	}

	@Test
	void moveGivesTheLowestFreeNumberAndTheNextRevisionNumberWhenTheNewOwnerHasTheNameInAnotherCase() {
		resources.store("c-1", NEW_OWNER, "GITHUB", 1);
		resources.store("c-2", NEW_OWNER, "GitHub_2", 1);
		resources.store("b-1", OLD_OWNER, "GitHub", 4);

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "GitHub_3", "github_3", 5));
	}

	/**
	 * {@code GitHub} is first in the order of the names. If it moved first, it would take the name {@code GitHub_2},
	 * and the resource with that name would get another one.
	 */
	@Test
	void moveMovesTheResourcesWithAFreeNameFirstWhenANumberedNameWouldTakeAFreeName() {
		resources.store("c-1", NEW_OWNER, "GitHub", 1);
		resources.store("b-1", OLD_OWNER, "GitHub", 1);
		resources.store("b-2", OLD_OWNER, "GitHub_2", 1);

		move();

		assertThat(resources.row("b-2")).isEqualTo(new Row("b-2", NEW_OWNER, "GitHub_2", "github_2", 1));
		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "GitHub_3", "github_3", 2));
	}

	@Test
	void moveKeepsTheResourcesOfOtherOwnersWhenTheyHaveTheSameNames() {
		resources.store("a-1", "user-a", "Desk", 1);
		resources.store("b-1", OLD_OWNER, "Desk", 1);

		move();

		assertThat(resources.row("a-1")).isEqualTo(new Row("a-1", "user-a", "Desk", "desk", 1));
	}

	@Test
	void moveRemovesTheEntriesOfTheOldOwnerAfterTheLastResourceWhenEachResourceMoved() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);
		resources.store("b-2", OLD_OWNER, "GitHub", 1);

		move();

		assertThat(resources.events()).containsExactly("write b-1", "write b-2", "remove the entries of user-b");
	}

	@Test
	void moveRemovesTheEntriesOfTheOldOwnerWhenTheOldOwnerHasNoResource() {
		move();

		assertThat(resources.events()).containsExactly("remove the entries of user-b");
	}

	@Test
	void moveGivesANumberWhenAnotherWriteTakesTheFreeNameBeforeTheWrite() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);
		resources.beforeNextWrite(() -> resources.store("c-1", NEW_OWNER, "desk", 1));

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "Desk_2", "desk_2", 2));
	}

	@Test
	void moveGivesTheNextNumberWhenAnotherWriteTakesTheNumberedNameBeforeTheWrite() {
		resources.store("c-1", NEW_OWNER, "GitHub", 1);
		resources.store("b-1", OLD_OWNER, "GitHub", 1);
		resources.beforeNextWrite(() -> resources.store("c-2", NEW_OWNER, "github_2", 1));

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "GitHub_3", "github_3", 2));
	}

	/** Without the condition on the revision number, the numbered form of the old name would replace the new name. */
	@Test
	void moveNumbersTheNewNameWhenAChangeGivesTheResourceAnotherNameBeforeTheWrite() {
		resources.store("c-1", NEW_OWNER, "GitHub", 1);
		resources.store("c-2", NEW_OWNER, "Desk", 1);
		resources.store("b-1", OLD_OWNER, "GitHub", 1);
		resources.beforeNextWrite(() -> resources.store("b-1", OLD_OWNER, "Desk", 2));

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "Desk_2", "desk_2", 3));
	}

	@Test
	void moveTriesTheResourceOnlyOnceWhenAnotherMoveGivesItToTheNewOwnerFirst() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);
		resources.beforeNextWrite(() -> resources.store("b-1", NEW_OWNER, "Desk", 1));

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "Desk", "desk", 1));
		assertThat(resources.events()).containsExactly("write b-1", "remove the entries of user-b");
	}

	@Test
	void moveMovesTheResourceWhenOnlyThe10thTrySucceeds() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);
		resources.failWrites("b-1", 9);

		move();

		assertThat(resources.row("b-1").owner()).isEqualTo(NEW_OWNER);
	}

	/** The message names the resource by its key only: a name can hold a value of the resource. */
	@Test
	void moveThrowsIllegalStateExceptionAndKeepsTheEntriesWhenEachOf10TriesFails() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);
		resources.store("b-2", OLD_OWNER, "GitHub", 1);
		resources.failWrites("b-2", 10);

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(this::move)
			.withMessageContaining("ticket b-2")
			.withMessageNotContaining("GitHub");

		assertThat(resources.row("b-1").owner()).as("the owner of the resource that moved before").isEqualTo(NEW_OWNER);
		assertThat(resources.row("b-2")).isEqualTo(new Row("b-2", OLD_OWNER, "GitHub", "github", 1));
		assertThat(resources.events()).hasSize(11).doesNotContain("remove the entries of user-b");
	}

	@Test
	void moveMovesTheOtherResourcesWhenASecondCallFollowsACallThatStopped() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);
		resources.store("b-2", OLD_OWNER, "GitHub", 1);
		resources.failWrites("b-2", 10);
		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(this::move);

		move();

		assertThat(resources.row("b-1")).isEqualTo(new Row("b-1", NEW_OWNER, "Desk", "desk", 1));
		assertThat(resources.row("b-2")).isEqualTo(new Row("b-2", NEW_OWNER, "GitHub", "github", 1));
		assertThat(resources.events()).endsWith("remove the entries of user-b");
	}

	@Test
	void moveThrowsIllegalArgumentExceptionAndWritesNothingWhenTheNewOwnerIsTheOldOwner() {
		resources.store("b-1", OLD_OWNER, "Desk", 1);

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> ownerMove.move(OLD_OWNER, OLD_OWNER));

		assertThat(resources.events()).isEmpty();
	}

	@Test
	void toStringShowsNoNameWhenANameRevisionIsWrittenAsText() {
		assertThat(new NameRevision("b-1", "GitHub", "github", 4)).hasToString("NameRevision[key=b-1, revision=4]");
	}

	private void move() {
		ownerMove.move(OLD_OWNER, NEW_OWNER);
	}

	private static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/** The fields of a stored resource that the move reads and writes. */
	private record Row(String key, String owner, String name, String nameKey, long revision) {

	}

	/** The resources of the tenant in memory, with the conditions of the database. */
	private static final class Resources implements MovableResources {

		private final Map<String, Row> rows = new LinkedHashMap<>();

		/** The writes of the move and the removals of the entries, in their order. */
		private final List<String> events = new ArrayList<>();

		private final Map<String, Integer> failures = new LinkedHashMap<>();

		private Runnable otherWrite = () -> {
		};

		void store(String key, String owner, String name, long revision) {
			rows.put(key, new Row(key, owner, name, nameKeyOf(name), revision));
		}

		/** Another request writes right before the next write of the move. */
		void beforeNextWrite(Runnable write) {
			otherWrite = write;
		}

		/** The next writes of the move to the resource meet a duplicate key, and nothing changes. */
		void failWrites(String key, int count) {
			failures.put(key, count);
		}

		Row row(String key) {
			return rows.get(key);
		}

		List<String> events() {
			return List.copyOf(events);
		}

		@Override
		public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
			return rows.values().stream()
				.filter(row -> row.owner().equals(ownerId))
				.sorted(Comparator.comparing(Row::nameKey))
				.map(Resources::fieldsOf)
				.toList();
		}

		@Override
		public Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key) {
			return Optional.ofNullable(rows.get(key))
				.filter(row -> row.owner().equals(ownerId))
				.map(Resources::fieldsOf);
		}

		@Override
		public boolean nameKeyInUse(String ownerId, String nameKey) {
			return rows.values().stream().anyMatch(row -> row.owner().equals(ownerId) && row.nameKey().equals(nameKey));
		}

		@Override
		public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
			beforeWrite(key);
			Row row = rows.get(key);
			return write(row, ownerId, newOwnerId, row.name(), row.nameKey(), row.revision());
		}

		@Override
		public boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
				String nameKey) {
			beforeWrite(key);
			Row row = rows.get(key);
			return row.revision() == revision && write(row, ownerId, newOwnerId, name, nameKey, revision + 1);
		}

		@Override
		public void removeUserEntries(String userId) {
			events.add("remove the entries of " + userId);
		}

		private void beforeWrite(String key) {
			events.add("write " + key);
			Runnable write = otherWrite;
			otherWrite = () -> {
			};
			write.run();
			int failuresLeft = failures.getOrDefault(key, 0);
			if (failuresLeft > 0) {
				failures.put(key, failuresLeft - 1);
				throw new DuplicateKeyException("The name key is in use.");
			}
		}

		private boolean write(Row row, String ownerId, String newOwnerId, String name, String nameKey, long revision) {
			if (!row.owner().equals(ownerId)) {
				return false;
			}
			if (nameKeyInUse(newOwnerId, nameKey)) {
				throw new DuplicateKeyException("The name key is in use.");
			}
			rows.put(row.key(), new Row(row.key(), newOwnerId, name, nameKey, revision));
			return true;
		}

		private static NameRevision fieldsOf(Row row) {
			return new NameRevision(row.key(), row.name(), row.nameKey(), row.revision());
		}

	}

}
