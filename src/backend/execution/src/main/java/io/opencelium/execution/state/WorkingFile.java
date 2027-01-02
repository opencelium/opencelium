package io.opencelium.execution.state;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import org.sqlite.JDBC;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.execution.state.WriteThread.Kind;

/// The SQLite file with the open runs of 1 process. The IDs, the aliases, the states and the numbers are readable in it,
/// so the caller must give each value and each job message encrypted. Each call returns only after its write.
public final class WorkingFile implements AutoCloseable {

	private static final Log LOG = LogFactory.getLog(WorkingFile.class);

	/// In `PRAGMA user_version`. A change of the tables, or of the bytes that the engine encrypts, needs a new number.
	private static final int FORMAT = 1;

	/// A large run must not hold the thread that writes for the full time of its delete, and 1 row can hold a large value.
	private static final int ROWS_OF_1_PART = 100;

	/// A nearly full disk can take a small write and still refuse a job message of some MB.
	private static final int SPACE_TO_WRITE_AGAIN_MB = 32;

	/// No alias has this character.
	static final char END_OF_A_ROUND = '/';

	static final char START_OF_A_NUMBER = ':';

	private static final String THE_FILE_HAS_THE_RUN = " WHERE EXISTS (SELECT 1 FROM run WHERE id = ?)";

	private static final List<String> TABLES_OF_THE_STEPS = List.of("saved_value", "step", "ended_round");

	private static final List<String> SCHEMA = List.of(
			"CREATE TABLE IF NOT EXISTS run (id TEXT NOT NULL PRIMARY KEY, tenant TEXT NOT NULL, job_message BLOB NOT NULL,"
					+ " started_at INTEGER, restarts INTEGER NOT NULL DEFAULT 0, used_run_time INTEGER NOT NULL DEFAULT 0,"
					+ " crashes INTEGER NOT NULL DEFAULT 0, crash_mark INTEGER NOT NULL DEFAULT 0)",
			"CREATE TABLE IF NOT EXISTS step (run TEXT NOT NULL, number INTEGER NOT NULL, alias TEXT NOT NULL,"
					+ " rounds TEXT NOT NULL, started_at INTEGER NOT NULL, loop_rounds INTEGER, open_request INTEGER,"
					+ " state TEXT, status_code INTEGER, branch TEXT, repeats INTEGER, requests INTEGER, done INTEGER,"
					+ " failed INTEGER, ended_at INTEGER, accepted INTEGER, errors BLOB, calculated BLOB, tries INTEGER,"
					+ " wait_end INTEGER, wait_length INTEGER, last_error BLOB, last_status_code INTEGER, login_failed INTEGER,"
					+ " request_errors BLOB,"
					+ " PRIMARY KEY (run, number))",
			"CREATE TABLE IF NOT EXISTS ended_round (run TEXT NOT NULL, rounds TEXT NOT NULL, PRIMARY KEY (run, rounds))",
			"CREATE TABLE IF NOT EXISTS saved_value (run TEXT NOT NULL, rounds TEXT NOT NULL, step INTEGER NOT NULL,"
					+ " value BLOB NOT NULL)",
			"CREATE INDEX IF NOT EXISTS saved_value_of_a_round ON saved_value (run, rounds)",
			"CREATE INDEX IF NOT EXISTS saved_value_of_a_step ON saved_value (run, step)");

	private final Connection connection;

	private final WriteThread writes;

	private final WorkingFolder folder;

	/// Set by a refused write. Only `canWrite` resets it, because a small write can work in the meantime.
	private final AtomicBoolean refusing = new AtomicBoolean();

	private volatile Runnable onRefusedWrite = () -> {
	};

	/// Only the thread that writes uses this. After the planned stop began, no run gets a crash mark.
	private boolean plannedStop;

	private WorkingFile(Connection connection, WorkingFolder folder, ThreadFactory threads) {
		this.connection = connection;
		this.folder = folder;
		this.writes = WriteThread.start(connection, threads);
	}

	/// Does its own work on the thread of the caller, so that the caller gets each error. The factory makes only the 1 thread
	/// that writes.
	public static WorkingFile open(Path dataDirectory, ThreadFactory threads) {
		try {
			WorkingFolder folder = WorkingFolder.prepare(dataDirectory);
			List<Path> librariesOfEarlierProcesses = folder.libraries();
			folder.loadLibrary();
			Connection connection = usableConnection(folder, dataDirectory);
			// Only now: before the lock, another process can still use them.
			WorkingFolder.delete(librariesOfEarlierProcesses);
			return new WorkingFile(connection, folder, threads);
		}
		catch (IOException failure) {
			throw new WorkingFileException("The folder of the working file in " + dataDirectory + " is not usable: "
					+ failure.getClass().getSimpleName() + ".", failure);
		}
	}

	/// `stop` runs on the thread of each write that SQLite refuses, for example on a full disk, before the write throws.
	public void onRefusedWrite(Runnable stop) {
		onRefusedWrite = stop;
	}

	/// Only a write shows a full disk, so this writes the format number again. After a refused write, the disk must also
	/// have room for a large one.
	public boolean canWrite() {
		try {
			write(Kind.STEP, connection -> {
				setTheFormat(connection);
				return true;
			});
		}
		catch (WorkingFileException failure) {
			return false;
		}
		if (!refusing.get()) {
			return true;
		}
		if (!hasSpaceToWriteAgain()) {
			return false;
		}
		refusing.set(false);
		return true;
	}

	private boolean hasSpaceToWriteAgain() {
		try {
			return folder.usableSpace() >= SPACE_TO_WRITE_AGAIN_MB * 1024L * 1024;
		}
		catch (IOException _) {
			// Without an answer of the host, only the small write counts.
			return true;
		}
	}

	/// The caller must give encrypted bytes: the file holds them as they are. Returns only after the disk has them.
	public void saveRun(String run, String tenant, byte[] jobMessage) {
		write(Kind.FORCED, connection -> {
			update(connection, "INSERT OR REPLACE INTO run (id, tenant, job_message, crash_mark) VALUES (?, ?, ?, ?)", run,
					tenant, jobMessage, plannedStop ? 0 : 1);
			return true;
		});
	}

	/// The flow of the run started, so a later process continues it.
	public void saveRunStart(String run, Instant at) {
		// Forced: the run record shows the run as running next. Without this start in the file, it can get no end then.
		write(Kind.FORCED, connection -> {
			update(connection, "UPDATE run SET started_at = ? WHERE id = ?", at.toEpochMilli(), run);
			return true;
		});
	}

	public void saveRestart(String run, int restarts) {
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE run SET restarts = ? WHERE id = ?", restarts, run);
			return true;
		});
	}

	/// How much of its longest run time the run used, also in earlier processes. Not forced: after a power failure, the
	/// run can get a short part of it again.
	public void saveUsedRunTime(String run, Duration used) {
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE run SET used_run_time = ? WHERE id = ?", used.toMillis(), run);
			return true;
		});
	}

	/// This and each later write of a run changes nothing when the file does not have the run. A step that the file has
	/// keeps its progress, so that its node continues.
	public void saveStart(String run, long step, String alias, List<Round> rounds, Instant at) {
		write(Kind.STEP, connection -> {
			update(connection, "INSERT INTO step (run, number, alias, rounds, started_at) SELECT ?, ?, ?, ?, ?"
					+ THE_FILE_HAS_THE_RUN + " ON CONFLICT (run, number) DO UPDATE SET started_at = excluded.started_at,"
					+ " state = NULL, status_code = NULL, branch = NULL, ended_at = NULL, accepted = NULL, errors = NULL",
					run, step, alias, textOf(rounds), at.toEpochMilli(), run);
			return true;
		});
	}

	/// 1 transaction, so that the file never has a LOOP with rounds and without its list.
	public void saveLoopRounds(String run, long step, int number, List<SavedValue> list) {
		write(Kind.STEP, connection -> {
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
		write(open ? Kind.FORCED : Kind.STEP, connection -> {
			update(connection, "UPDATE step SET open_request = ? WHERE run = ? AND number = ?", open ? 1 : null, run,
					step);
			return true;
		});
	}

	/// `requests` is the number of the requests of a divided list, `null` for another node.
	public void saveCalculated(String run, long step, byte[] values, @Nullable Integer requests) {
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET calculated = ?, requests = ? WHERE run = ? AND number = ?", values,
					requests, run, step);
			return true;
		});
	}

	/// 1 transaction, so that a request that failed counts as a try as soon as it is not open any more.
	public void saveTries(String run, long step, SavedTries tries, boolean noRequestIsOpen) {
		Instant waitEnd = tries.waitEnd();
		Duration waitLength = tries.waitLength();
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET tries = ?, repeats = ?, wait_end = ?, wait_length = ?, last_error = ?,"
					+ " last_status_code = ?, open_request = CASE WHEN ? THEN NULL ELSE open_request END"
					+ " WHERE run = ? AND number = ?", tries.failed(), tries.repeats(),
					waitEnd == null ? null : waitEnd.toEpochMilli(), waitLength == null ? null : waitLength.toMillis(),
					tries.error(), tries.statusCode(), noRequestIsOpen ? 1 : 0, run, step);
			return true;
		});
	}

	/// 1 request of a divided list ended. 1 transaction, so that the file never counts it without its values.
	public void saveRequestEnd(String run, long step, int done, int failed, boolean loginFailed,
			byte @Nullable [] errors, int repeats, List<SavedValue> values) {
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET done = ?, failed = ?, login_failed = ?, request_errors = ?, repeats = ?,"
					+ " tries = NULL, wait_end = NULL, wait_length = NULL, last_error = NULL, last_status_code = NULL,"
					+ " open_request = NULL"
					+ " WHERE run = ? AND number = ?", done, failed, loginFailed ? 1 : null, errors, repeats, run, step);
			for (SavedValue value : values) {
				insert(connection, run, step, value);
			}
			return true;
		});
	}

	/// Replaces the values of a step that did not end: what the later nodes read from its request.
	public void saveRequestValues(String run, long step, List<SavedValue> values) {
		write(Kind.STEP, connection -> {
			deleteValuesOf(connection, run, step);
			for (SavedValue value : values) {
				insert(connection, run, step, value);
			}
			return true;
		});
	}

	/// 1 transaction, so that the file never has the end of a node without its values. A stopped node executes again in a
	/// later process, so the file keeps its progress.
	public void saveEnd(long step, SavedEnd end, List<SavedValue> values) {
		NodeEndReport report = end.report();
		RequestCounts requests = report.requests();
		boolean stopped = report.state() == NodeEndState.STOPPED;
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE step SET state = ?, status_code = ?, branch = ?, repeats = ?,"
					+ " requests = COALESCE(?, requests), done = COALESCE(?, done), failed = COALESCE(?, failed),"
					+ " ended_at = ?, accepted = ?, errors = ? WHERE run = ? AND number = ?", report.state().name(),
					report.statusCode(), report.branch() == null ? null : report.branch().name(), report.repeats(),
					requests == null ? null : requests.total(), requests == null ? null : requests.done(),
					requests == null ? null : requests.failed(), end.at().toEpochMilli(), end.accepted() ? 1 : null,
					end.errors(), report.run(), step);
			if (!stopped) {
				update(connection, "UPDATE step SET calculated = NULL, tries = NULL, wait_end = NULL, wait_length = NULL,"
						+ " last_error = NULL, last_status_code = NULL, login_failed = NULL, request_errors = NULL"
						+ " WHERE run = ? AND number = ?", report.run(), step);
				deleteValuesOf(connection, report.run(), step);
			}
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
		write(Kind.STEP, connection -> {
			update(connection, "INSERT OR REPLACE INTO ended_round (run, rounds) SELECT ?, ?" + THE_FILE_HAS_THE_RUN, run,
					ended, run);
			update(connection, "DELETE FROM saved_value WHERE run = ? AND rounds >= ? AND rounds < ?", run, ended, after);
			return true;
		});
	}

	/// Marks each run first, so that a crash during the read of a run counts for it.
	public List<StoredRun> savedRuns() {
		write(Kind.STEP, connection -> {
			if (!plannedStop) {
				update(connection, "UPDATE run SET crash_mark = 1");
			}
			return true;
		});
		return read(SavedRows::runs);
	}

	/// The run is over for this process, so a later crash must not count for it.
	public void removeCrashMark(String run) {
		write(Kind.STEP, connection -> {
			update(connection, "UPDATE run SET crash_mark = 0 WHERE id = ?", run);
			return true;
		});
	}

	/// For the planned stop, before it waits: the host can end the process before the runs end, and this is no crash.
	public void removeCrashMarks() {
		write(Kind.STEP, connection -> {
			plannedStop = true;
			update(connection, "UPDATE run SET crash_mark = 0");
			return true;
		});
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
		write(Kind.DELETE, connection -> deleteAPart(connection, run));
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

	private void write(Kind kind, WriteThread.Write write) {
		try {
			writes.write(kind, write);
		}
		catch (WorkingFileException failure) {
			if (failure.isRefusedWrite()) {
				logTheFirst(failure.getCause());
				onRefusedWrite.run();
			}
			throw failure;
		}
	}

	private void logTheFirst(Throwable cause) {
		if (!refusing.getAndSet(true)) {
			// Only the name of the code: the text of the exception can have more than the cause.
			String name = cause instanceof SQLiteException ofSqlite ? ofSqlite.getResultCode().name()
					: cause.getClass().getName();
			LOG.error("A write into the working file failed with " + name + ". The open runs of this process fail, and it"
					+ " gets no new run until it can write again and its disk has " + SPACE_TO_WRITE_AGAIN_MB
					+ " MB of free space.");
		}
	}

	/// Only another format number and damage give an empty file. SQLite's check reports a page that the disk cannot read as
	/// damage too, and this is intended: its data is not readable. After each other failure, the file stays as it is.
	private static Connection usableConnection(WorkingFolder folder, Path dataDirectory) throws IOException {
		Optional<Connection> connection = lockedConnection(folder.database(), dataDirectory);
		if (connection.isPresent()) {
			return connection.get();
		}
		LOG.error("The working file in the data directory " + dataDirectory + " is damaged or has another format number."
				+ " The engine deletes it and starts with an empty one.");
		folder.deleteDatabase();
		return lockedConnection(folder.database(), dataDirectory).orElseThrow(() -> new WorkingFileException(
				"The new working file in the data directory " + dataDirectory + " is not usable."));
	}

	/// Empty for a damaged file and for one with another format number.
	private static Optional<Connection> lockedConnection(Path database, Path dataDirectory) {
		try {
			// As a URI, so that no character of the path is a parameter of the driver.
			Connection connection = JDBC.createConnection("jdbc:sqlite:" + database.toUri().toASCIIString(),
					new Properties());
			try {
				if (prepare(connection)) {
					return Optional.of(connection);
				}
				connection.close();
				return Optional.empty();
			}
			catch (SQLException | RuntimeException failure) {
				connection.close();
				throw failure;
			}
		}
		catch (SQLException failure) {
			if (isDamage(failure)) {
				return Optional.empty();
			}
			boolean inUse = failure instanceof SQLiteException ofSqlite
					&& ofSqlite.getResultCode() == SQLiteErrorCode.SQLITE_BUSY;
			throw new WorkingFileException(inUse
					? "Another process uses the data directory " + dataDirectory
							+ ". Each process must have its own data directory."
					: "The working file in the data directory " + dataDirectory + " does not open.", failure);
		}
	}

	private static boolean isDamage(SQLException failure) {
		return failure instanceof SQLiteException ofSqlite
				&& (ofSqlite.getErrorCode() == SQLiteErrorCode.SQLITE_CORRUPT.code
						|| ofSqlite.getErrorCode() == SQLiteErrorCode.SQLITE_NOTADB.code);
	}

	/// `false` for a damaged file and for one with another format number.
	private static boolean prepare(Connection connection) throws SQLException {
		// The exclusive lock must come before the journal mode: SQLite then makes no shared memory file.
		for (String pragma : List.of("busy_timeout = 0", "locking_mode = EXCLUSIVE", "secure_delete = ON",
				"temp_store = MEMORY", "fullfsync = ON", "checkpoint_fullfsync = ON", "journal_mode = WAL")) {
			WriteThread.execute(connection, "PRAGMA " + pragma);
		}
		WriteThread.execute(connection, "BEGIN");
		// Not the quick check: it does not compare an index with its table, and so misses a changed run ID.
		if (!"ok".equals(firstValueOf(connection, "PRAGMA integrity_check(1)"))) {
			return false;
		}
		boolean isNew = "0".equals(firstValueOf(connection, "SELECT COUNT(*) FROM sqlite_master"));
		if (!isNew && !String.valueOf(FORMAT).equals(firstValueOf(connection, "PRAGMA user_version"))) {
			return false;
		}
		for (String table : SCHEMA) {
			WriteThread.execute(connection, table);
		}
		if (isNew) {
			setTheFormat(connection);
		}
		update(connection, "UPDATE run SET crashes = crashes + 1, crash_mark = 0 WHERE crash_mark = 1");
		// The delete of a run can end between 2 of its parts.
		for (String table : TABLES_OF_THE_STEPS) {
			WriteThread.execute(connection, "DELETE FROM " + table + " WHERE run NOT IN (SELECT id FROM run)");
		}
		WriteThread.execute(connection, "COMMIT");
		WriteThread.cutTheSideFile(connection);
		return true;
	}

	private static void setTheFormat(Connection connection) throws SQLException {
		WriteThread.execute(connection, "PRAGMA user_version = " + FORMAT);
	}

	private static @Nullable String firstValueOf(Connection connection, String query) throws SQLException {
		try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery(query)) {
			return row.next() ? row.getString(1) : null;
		}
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

	private static void deleteValuesOf(Connection connection, String run, long step) throws SQLException {
		update(connection, "DELETE FROM saved_value WHERE run = ? AND step = ?", run, step);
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
