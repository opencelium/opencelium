package io.opencelium.execution.state;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ThreadFactory;

import org.sqlite.JDBC;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.execution.state.WriteThread.Kind;

/// The SQLite file with the open runs of 1 process. The IDs, the aliases, the states and the numbers are readable in it,
/// so the caller must give each value and each job message encrypted. Each call returns only after its write.
public final class WorkingFile implements AutoCloseable {

	/// A large run must not hold the thread that writes for the full time of its delete, and 1 row can hold a large value.
	private static final int ROWS_OF_1_PART = 100;

	/// No alias has this character.
	private static final char END_OF_A_ROUND = '/';

	private static final String THE_FILE_HAS_THE_RUN = " WHERE EXISTS (SELECT 1 FROM run WHERE id = ?)";

	private static final List<String> TABLES_OF_THE_STEPS = List.of("saved_value", "step", "ended_round");

	private static final List<String> SCHEMA = List.of(
			"CREATE TABLE IF NOT EXISTS run (id TEXT NOT NULL PRIMARY KEY, tenant TEXT NOT NULL, job_message BLOB NOT NULL)",
			"CREATE TABLE IF NOT EXISTS step (run TEXT NOT NULL, number INTEGER NOT NULL, alias TEXT NOT NULL,"
					+ " rounds TEXT NOT NULL, state TEXT, status_code INTEGER, branch TEXT, repeats INTEGER,"
					+ " requests INTEGER, done INTEGER, failed INTEGER, PRIMARY KEY (run, number))",
			"CREATE TABLE IF NOT EXISTS ended_round (run TEXT NOT NULL, rounds TEXT NOT NULL, PRIMARY KEY (run, rounds))",
			"CREATE TABLE IF NOT EXISTS saved_value (run TEXT NOT NULL, rounds TEXT NOT NULL, step INTEGER NOT NULL,"
					+ " value BLOB NOT NULL)",
			"CREATE INDEX IF NOT EXISTS saved_value_of_a_round ON saved_value (run, rounds)");

	private final Connection connection;

	private final WriteThread writes;

	private WorkingFile(Connection connection, ThreadFactory threads) {
		this.connection = connection;
		this.writes = WriteThread.start(connection, threads);
	}

	/// Does its own work on the thread of the caller, so that the caller gets each error. The factory makes only the 1 thread
	/// that writes.
	public static WorkingFile open(Path dataDirectory, ThreadFactory threads) {
		try {
			WorkingFolder folder = WorkingFolder.prepare(dataDirectory);
			List<Path> librariesOfEarlierProcesses = folder.libraries();
			folder.loadLibrary();
			Connection connection = lockedConnection(folder.database(), dataDirectory);
			// Only now: before the lock, another process can still use them.
			WorkingFolder.delete(librariesOfEarlierProcesses);
			return new WorkingFile(connection, threads);
		}
		catch (IOException failure) {
			throw new WorkingFileException("The folder of the working file in " + dataDirectory + " is not usable: "
					+ failure.getClass().getSimpleName() + ".", failure);
		}
	}

	/// The caller must give encrypted bytes: the file holds them as they are. Returns only after the disk has them.
	public void saveRun(String run, String tenant, byte[] jobMessage) {
		writes.write(Kind.FORCED, connection -> {
			update(connection, "INSERT OR REPLACE INTO run (id, tenant, job_message) VALUES (?, ?, ?)", run, tenant,
					jobMessage);
			return true;
		});
	}

	/// This and each later write of a run changes nothing when the file does not have the run.
	public void saveStart(String run, long step, String alias, List<Round> rounds) {
		writes.write(Kind.STEP, connection -> {
			update(connection, "INSERT OR REPLACE INTO step (run, number, alias, rounds) SELECT ?, ?, ?, ?"
					+ THE_FILE_HAS_THE_RUN, run, step, alias, textOf(rounds), run);
			return true;
		});
	}

	public void saveValue(String run, long step, SavedValue value) {
		writes.write(Kind.STEP, connection -> {
			insert(connection, run, step, value);
			return true;
		});
	}

	/// 1 transaction, so that the file never has the end of a node without its values.
	public void saveEnd(long step, NodeEndReport end, List<SavedValue> values) {
		RequestCounts requests = end.requests();
		writes.write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET state = ?, status_code = ?, branch = ?, repeats = ?, requests = ?,"
					+ " done = ?, failed = ? WHERE run = ? AND number = ?", end.state().name(), end.statusCode(),
					end.branch() == null ? null : end.branch().name(), end.repeats(),
					requests == null ? null : requests.total(), requests == null ? null : requests.done(),
					requests == null ? null : requests.failed(), end.run(), step);
			for (SavedValue value : values) {
				insert(connection, end.run(), step, value);
			}
			return true;
		});
	}

	/// Also deletes the values of the round and of each round in it.
	public void saveRoundEnd(String run, List<Round> rounds) {
		String ended = textOf(rounds);
		// The text of a round in this one starts with this text, and no other one does.
		String after = ended.substring(0, ended.length() - 1) + (char) (END_OF_A_ROUND + 1);
		writes.write(Kind.STEP, connection -> {
			update(connection, "INSERT OR REPLACE INTO ended_round (run, rounds) SELECT ?, ?" + THE_FILE_HAS_THE_RUN, run,
					ended, run);
			update(connection, "DELETE FROM saved_value WHERE run = ? AND rounds >= ? AND rounds < ?", run, ended, after);
			return true;
		});
	}

	/// Returns only after the files hold no data of the run. After a failure, the file tries the delete again later.
	public void deleteRun(String run) {
		writes.write(Kind.DELETE, connection -> deleteAPart(connection, run));
	}

	@Override
	public void close() {
		writes.close();
		try {
			connection.close();
		}
		catch (SQLException failure) {
			throw new WorkingFileException("The working file did not close.", failure);
		}
	}

	private static Connection lockedConnection(Path database, Path dataDirectory) {
		try {
			// As a URI, so that no character of the path is a parameter of the driver.
			Connection connection = JDBC.createConnection("jdbc:sqlite:" + database.toUri().toASCIIString(),
					new Properties());
			try {
				prepare(connection);
				return connection;
			}
			catch (SQLException | RuntimeException failure) {
				connection.close();
				throw failure;
			}
		}
		catch (SQLException failure) {
			boolean inUse = failure instanceof SQLiteException ofSqlite
					&& ofSqlite.getResultCode() == SQLiteErrorCode.SQLITE_BUSY;
			throw new WorkingFileException(inUse
					? "Another process uses the data directory " + dataDirectory
							+ ". Each process must have its own data directory."
					: "The working file in the data directory " + dataDirectory + " does not open.", failure);
		}
	}

	private static void prepare(Connection connection) throws SQLException {
		// The exclusive lock must come before the journal mode: SQLite then makes no shared memory file.
		for (String pragma : List.of("busy_timeout = 0", "locking_mode = EXCLUSIVE", "secure_delete = ON",
				"temp_store = MEMORY", "fullfsync = ON", "checkpoint_fullfsync = ON", "journal_mode = WAL")) {
			WriteThread.execute(connection, "PRAGMA " + pragma);
		}
		WriteThread.execute(connection, "BEGIN");
		for (String table : SCHEMA) {
			WriteThread.execute(connection, table);
		}
		// No process continues the run of an earlier one, so its data has no use.
		WriteThread.execute(connection, "DELETE FROM run");
		for (String table : TABLES_OF_THE_STEPS) {
			WriteThread.execute(connection, "DELETE FROM " + table);
		}
		WriteThread.execute(connection, "COMMIT");
		WriteThread.cutTheSideFile(connection);
	}

	private static boolean deleteAPart(Connection connection, String run) throws SQLException {
		// The row of the run goes first, so that no later write adds data of it.
		update(connection, "DELETE FROM run WHERE id = ?", run);
		int left = ROWS_OF_1_PART;
		for (String table : TABLES_OF_THE_STEPS) {
			left -= update(connection,
					"DELETE FROM " + table + " WHERE rowid IN (SELECT rowid FROM " + table + " WHERE run = ? LIMIT ?)",
					run, left);
			if (left == 0) {
				return false;
			}
		}
		return true;
	}

	private static void insert(Connection connection, String run, long step, SavedValue value) throws SQLException {
		update(connection, "INSERT INTO saved_value (run, rounds, step, value) SELECT ?, ?, ?, ?" + THE_FILE_HAS_THE_RUN,
				run, textOf(value.rounds()), step, value.value(), run);
	}

	private static int update(Connection connection, String sql, Object... values) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			for (int i = 0; i < values.length; i++) {
				statement.setObject(i + 1, values[i]);
			}
			return statement.executeUpdate();
		}
	}

	private static String textOf(List<Round> rounds) {
		StringBuilder text = new StringBuilder();
		rounds.forEach(round -> text.append(round.loop()).append(':').append(round.number()).append(END_OF_A_ROUND));
		return text.toString();
	}

}
