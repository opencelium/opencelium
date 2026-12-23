package io.opencelium.core.connector.store;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import io.opencelium.core.share.move.NameRevision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The move of the connectors of a deleted OpenCelium user meets other writes that run at the same time: a write that
 * takes the numbered name of a moved connector for the new owner first, a change that raises the revision number of a
 * moved connector, and another move of the same connector. The move then reads the connector again and tries again, up
 * to 10 tries for 1 connector. A connector that the old owner does not own any more needs no further try. After 10
 * tries the move stops, and the connector stays with the old owner, so that a second delete continues it.
 * <p>
 * A fake repository holds the connectors in memory with the conditions of the database: a write applies only while the
 * old owner owns the connector, a write with a new name only at the revision number that the move read, and the name
 * keys of 1 owner are unique. Each fake of another write acts right before the write of the move.
 */
class ConnectorMoveTest {

	/** The number of tries for 1 connector that stops a move. */
	private static final int TRIES = 10;

	private static final String OLD_OWNER = "user-b";

	private static final String NEW_OWNER = "user-c";

	@Test
	void moveGivesTheNextNumberWhenAnotherWriteTakesTheNumberedNameBeforeTheWrite() {
		MoveRepository connectors = new MoveRepository();
		connectors.store("c-1", NEW_OWNER, "GitHub", 1);
		connectors.store("b-1", OLD_OWNER, "GitHub", 1);
		connectors.takeAtWrite("github_2");

		new ConnectorMove(connectors).move(OLD_OWNER, NEW_OWNER);

		assertThat(connectors.row("b-1")).as("the moved connector")
			.isEqualTo(new Row("b-1", NEW_OWNER, "GitHub_3", "github_3", 2));
		assertThat(connectors.removals()).as("the removals of the ACL entries of the old owner").containsExactly(OLD_OWNER);
	}

	@Test
	void moveWritesTheNewNameAtTheNextRevisionWhenAChangeRaisesTheRevisionBeforeTheWrite() {
		MoveRepository connectors = new MoveRepository();
		connectors.store("c-1", NEW_OWNER, "GitHub", 1);
		connectors.store("b-1", OLD_OWNER, "GitHub", 1);
		connectors.raiseRevisionAtWrites(1);

		new ConnectorMove(connectors).move(OLD_OWNER, NEW_OWNER);

		assertThat(connectors.row("b-1")).as("the moved connector")
			.isEqualTo(new Row("b-1", NEW_OWNER, "GitHub_2", "github_2", 3));
		assertThat(connectors.writes()).as("the writes of the move").isEqualTo(2);
	}

	@Test
	void moveEndsWithoutAnErrorWhenAnotherMoveGivesTheConnectorToTheNewOwnerFirst() {
		MoveRepository connectors = new MoveRepository();
		connectors.store("b-1", OLD_OWNER, "Desk", 1);
		connectors.moveByAnotherCallAtWrite();

		new ConnectorMove(connectors).move(OLD_OWNER, NEW_OWNER);

		assertThat(connectors.row("b-1")).as("the moved connector").isEqualTo(new Row("b-1", NEW_OWNER, "Desk", "desk", 1));
		assertThat(connectors.writes()).as("the writes of the move").isEqualTo(1);
		assertThat(connectors.removals()).as("the removals of the ACL entries of the old owner").containsExactly(OLD_OWNER);
	}

	@Test
	void moveThrowsIllegalStateExceptionAfter10TriesWhenEachWriteMeetsADuplicateKey() {
		MoveRepository connectors = new MoveRepository();
		connectors.store("b-1", OLD_OWNER, "Desk", 1);
		connectors.failEachWrite();
		ConnectorMove move = new ConnectorMove(connectors);

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> move.move(OLD_OWNER, NEW_OWNER))
			.withMessageContaining("connector b-1");

		assertThat(connectors.writes()).as("the writes of the move").isEqualTo(TRIES);
		assertThat(connectors.row("b-1")).as("the connector that did not move")
			.isEqualTo(new Row("b-1", OLD_OWNER, "Desk", "desk", 1));
		assertThat(connectors.removals()).as("the removals of the ACL entries of the old owner").isEmpty();
	}

	@Test
	void moveThrowsIllegalArgumentExceptionWhenTheNewOwnerIsTheOldOwner() {
		MoveRepository connectors = new MoveRepository();
		connectors.store("b-1", OLD_OWNER, "Desk", 1);
		ConnectorMove move = new ConnectorMove(connectors);

		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> move.move(OLD_OWNER, OLD_OWNER));

		assertThat(connectors.writes()).as("the writes of the move").isZero();
		assertThat(connectors.removals()).as("the removals of the ACL entries").isEmpty();
	}

	/** The longest connector name has 100 characters, so the end of the name gives place to the number. */
	@Test
	void moveCutsTheNameTo100CharactersWithTheNumberWhenTheNewOwnerHasTheLongestName() {
		MoveRepository connectors = new MoveRepository();
		connectors.store("c-1", NEW_OWNER, "d".repeat(100), 1);
		connectors.store("b-1", OLD_OWNER, "d".repeat(100), 1);

		new ConnectorMove(connectors).move(OLD_OWNER, NEW_OWNER);

		assertThat(connectors.row("b-1").name()).as("the name of the moved connector").isEqualTo("d".repeat(98) + "_2");
	}

	/** The fields of a stored connector that the move reads and writes. */
	private record Row(String key, String owner, String name, String nameKey, long revision) {

	}

	/**
	 * The connectors of the tenant in memory, with the conditions of the database. The fakes of other writes act right
	 * before a write of the move: a write that takes a name key for the new owner, a change that raises the revision
	 * number, and another move that gives the connector to the new owner.
	 */
	private static final class MoveRepository extends ConnectorRepository {

		/** The stored connectors by their connector key, in the order of the writes. */
		private final Map<String, Row> rows = new LinkedHashMap<>();

		private final List<String> removals = new ArrayList<>();

		private Set<String> takenAtWrite = Set.of();

		private int raisedRevisions;

		private boolean movedByAnotherCall;

		private boolean failEachWrite;

		private int writes;

		MoveRepository() {
			super(null, null);
		}

		void store(String key, String owner, String name, long revision) {
			rows.put(key, new Row(key, owner, name, ConnectorDocument.nameKeyOf(name), revision));
		}

		/** Another write takes the name key for the new owner right before the first write of the move with it. */
		void takeAtWrite(String nameKey) {
			takenAtWrite = Set.of(nameKey);
		}

		/** A change raises the revision number of the connector right before each of the first writes of the move. */
		void raiseRevisionAtWrites(int count) {
			raisedRevisions = count;
		}

		/** Another move gives the connector to the new owner right before the first write of the move. */
		void moveByAnotherCallAtWrite() {
			movedByAnotherCall = true;
		}

		/** Each write of the move meets a duplicate key, and nothing changes. */
		void failEachWrite() {
			failEachWrite = true;
		}

		Row row(String key) {
			return rows.get(key);
		}

		int writes() {
			return writes;
		}

		List<String> removals() {
			return List.copyOf(removals);
		}

		@Override
		public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
			return rows.values().stream()
				.filter(row -> row.owner().equals(ownerId))
				.sorted(Comparator.comparing(Row::nameKey).thenComparing(Row::key))
				.map(MoveRepository::fieldsOf)
				.toList();
		}

		@Override
		public Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key) {
			return Optional.ofNullable(rows.get(key)).filter(row -> row.owner().equals(ownerId))
				.map(MoveRepository::fieldsOf);
		}

		@Override
		public boolean nameKeyInUse(String ownerId, String nameKey) {
			return rows.values().stream().anyMatch(row -> row.owner().equals(ownerId) && row.nameKey().equals(nameKey));
		}

		@Override
		public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
			Row row = beforeWrite(key, newOwnerId, rows.get(key).nameKey());
			return write(row, ownerId, newOwnerId, row.name(), row.nameKey(), row.revision());
		}

		@Override
		public boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
				String nameKey) {
			Row row = beforeWrite(key, newOwnerId, nameKey);
			return row.revision() == revision && write(row, ownerId, newOwnerId, name, nameKey, revision + 1);
		}

		@Override
		public void removeUserEntries(String userId) {
			removals.add(userId);
		}

		/** Counts the write and lets the fakes of other writes act; gives the stored connector after them. */
		private Row beforeWrite(String key, String newOwnerId, String nameKey) {
			writes++;
			if (failEachWrite) {
				throw new DuplicateKeyException("The name key is in use.");
			}
			if (takenAtWrite.contains(nameKey)) {
				takenAtWrite = Set.of();
				store("other-" + writes, newOwnerId, nameKey, 1);
			}
			Row row = rows.get(key);
			if (raisedRevisions > 0) {
				raisedRevisions--;
				row = new Row(row.key(), row.owner(), row.name(), row.nameKey(), row.revision() + 1);
				rows.put(key, row);
			}
			if (movedByAnotherCall) {
				movedByAnotherCall = false;
				row = new Row(row.key(), newOwnerId, row.name(), row.nameKey(), row.revision());
				rows.put(key, row);
			}
			return row;
		}

		/** The write with the conditions of the database: the old owner owns it, and the name key is free. */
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
