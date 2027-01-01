package io.opencelium.execution.state;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.Nullable;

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
	static final char END_OF_A_ROUND = '/';

	static final char START_OF_A_NUMBER = ':';

	private static final String THE_FILE_HAS_THE_RUN = " WHERE EXISTS (SELECT 1 FROM run WHERE id = ?)";

	private static final List<String> TABLES_OF_THE_STEPS = List.of("saved_value", "step", "ended_round");

	private static final List<String> SCHEMA = List.of(
			"CREATE TABLE IF NOT EXISTS run (id TEXT NOT NULL PRIMARY KEY, tenant TEXT NOT NULL, job_message BLOB NOT NULL,"
					+ " started_at INTEGER, restarts INTEGER NOT NULL DEFAULT 0)",
			"CREATE TABLE IF NOT EXISTS step (run TEXT NOT NULL, number INTEGER NOT NULL, alias TEXT NOT NULL,"
					+ " rounds TEXT NOT NULL, started_at INTEGER NOT NULL, loop_rounds INTEGER, open_request INTEGER,"
					+ " state TEXT, status_code INTEGER, branch TEXT, repeats INTEGER, requests INTEGER, done INTEGER,"
					+ " failed INTEGER, ended_at INTEGER, accepted INTEGER, errors BLOB, PRIMARY KEY (run, number))",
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

	/// The flow of the run started, so a later process continues it.
	public void saveRunStart(String run, Instant at) {
		// Forced: the run record shows the run as running next. Without this start in the file, it can get no end then.
		writes.write(Kind.FORCED, connection -> {
			update(connection, "UPDATE run SET started_at = ? WHERE id = ?", at.toEpochMilli(), run);
			return true;
		});
	}

	public void saveRestart(String run, int restarts) {
		writes.write(Kind.STEP, connection -> {
			update(connection, "UPDATE run SET restarts = ? WHERE id = ?", restarts, run);
			return true;
		});
	}

	/// This and each later write of a run changes nothing when the file does not have the run.
	public void saveStart(String run, long step, String alias, List<Round> rounds, Instant at) {
		writes.write(Kind.STEP, connection -> {
			update(connection, "INSERT OR REPLACE INTO step (run, number, alias, rounds, started_at) SELECT ?, ?, ?, ?, ?"
					+ THE_FILE_HAS_THE_RUN, run, step, alias, textOf(rounds), at.toEpochMilli(), run);
			return true;
		});
	}

	/// 1 transaction, so that the file never has a LOOP with rounds and without its list.
	public void saveLoopRounds(String run, long step, int number, List<SavedValue> list) {
		writes.write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET loop_rounds = ? WHERE run = ? AND number = ?", number, run, step);
			for (SavedValue value : list) {
				insert(connection, run, step, value);
			}
			return true;
		});
	}

	/// With `true`, it returns only after the disk has the mark: a request that is not safe to send again goes out after
	/// that, so that no later process sends it a second time, also after a power failure.
	public void saveOpenRequest(String run, long step, boolean open) {
		writes.write(open ? Kind.FORCED : Kind.STEP, connection -> {
			update(connection, "UPDATE step SET open_request = ? WHERE run = ? AND number = ?", open ? 1 : null, run,
					step);
			return true;
		});
	}

	/// 1 transaction, so that the file never has the end of a node without its values.
	public void saveEnd(long step, SavedEnd end, List<SavedValue> values) {
		NodeEndReport report = end.report();
		RequestCounts requests = report.requests();
		writes.write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET state = ?, status_code = ?, branch = ?, repeats = ?, requests = ?,"
					+ " done = ?, failed = ?, ended_at = ?, accepted = ?, errors = ? WHERE run = ? AND number = ?",
					report.state().name(), report.statusCode(), report.branch() == null ? null : report.branch().name(),
					report.repeats(), requests == null ? null : requests.total(),
					requests == null ? null : requests.done(), requests == null ? null : requests.failed(),
					end.at().toEpochMilli(), end.accepted() ? 1 : null, end.errors(), report.run(), step);
			for (SavedValue value : values) {
				insert(connection, report.run(), step, value);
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

	public List<StoredRun> savedRuns() {
		return read(SavedRows::runs);
	}

	/// `null` when the file does not have the run.
	public byte @Nullable [] jobMessageOf(String run) {
		return read(connection -> SavedRows.jobMessage(connection, run));
	}

	/// `null` when the file does not have the run.
	public @Nullable SavedState stateOf(String run) {
		return read(connection -> SavedRows.stateOf(connection, run));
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
		// The delete of a run can end between 2 of its parts.
		for (String table : TABLES_OF_THE_STEPS) {
			WriteThread.execute(connection, "DELETE FROM " + table + " WHERE run NOT IN (SELECT id FROM run)");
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

	/// On the thread that writes, because only it uses the connection.
	private <T> T read(Read<T> read) {
		AtomicReference<T> result = new AtomicReference<>();
		writes.write(Kind.STEP, connection -> {
			result.set(read.from(connection));
			return true;
		});
		return result.get();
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
		rounds.forEach(round -> text.append(round.loop())
			.append(START_OF_A_NUMBER)
			.append(round.number())
			.append(END_OF_A_ROUND));
		return text.toString();
	}

	@FunctionalInterface
	private interface Read<T> {

		T from(Connection connection) throws SQLException;

	}

}
