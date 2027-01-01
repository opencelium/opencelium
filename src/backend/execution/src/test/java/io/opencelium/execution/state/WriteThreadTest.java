package io.opencelium.execution.state;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.opencelium.execution.state.WriteThread.Kind;
import io.opencelium.execution.state.WriteThread.Write;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A write that fails, for example without memory or on a full disk. All runs of the process share the 1 thread, so a failure
/// of 1 run must not end the writes of the others.
@Timeout(60)
class WriteThreadTest {

	private final CountDownLatch mayWrite = new CountDownLatch(1);

	private final ThreadFactory held = work -> Thread.ofPlatform().daemon().unstarted(() -> {
		awaitTheTest();
		work.run();
	});

	private final List<String> tries = new CopyOnWriteArrayList<>();

	private Connection connection;

	private WriteThread writes;

	@BeforeEach
	void startTheThread() throws Exception {
		connection = DriverManager.getConnection("jdbc:sqlite::memory:");
		WriteThread.execute(connection, "CREATE TABLE run (id TEXT)");
		writes = WriteThread.start(connection, held);
	}

	@AfterEach
	void endTheThread() throws Exception {
		mayWrite.countDown();
		writes.close();
		connection.close();
	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	void writeFailsAndTheNextOneWorksWhenTheMemoryIsNotEnough(Kind kind) throws Exception {
		mayWrite.countDown();
		OutOfMemoryError noMemory = new OutOfMemoryError("The test gives no memory.");

		WorkingFileException failed = assertThrows(WorkingFileException.class, () -> writes.write(kind, connection -> {
			insert(connection, "without memory");
			throw noMemory;
		}));
		writes.write(Kind.STEP, connection -> insert(connection, "next"));

		assertSame(noMemory, failed.getCause());
		assertEquals(List.of("next"), runs(writes));
	}

	/// The engine asks for a delete only 1 time, so the data of an ended run would stay until the next start.
	@Test
	void writeTriesADeleteAgainAfterTheNextWriteWhenTheWriteOfAnotherRunFailedIt() throws Exception {
		insert(connection, "ended");
		RunningCall<Object> delete = waiting(writes, Kind.DELETE, connection -> delete(connection, "ended"));
		RunningCall<Object> other = waiting(writes, Kind.STEP, _ -> {
			throw new SQLException("The test lets the write of the other run fail.");
		});
		mayWrite.countDown();
		assertEquals(WorkingFileException.class, delete.failure().getClass(), "the failure of the delete");
		assertEquals(WorkingFileException.class, other.failure().getClass(), "the failure of the other run");

		// The read is the next write of the thread, so the second try comes directly after it.
		assertEquals(List.of("ended"), runs(writes), "the data after the failure");
		assertEquals(List.of(), runs(writes), "the data after the next write");
		assertEquals(2, tries.size(), "the tries of the delete");
	}

	@Test
	void writeWorksWhenAnEarlierDeleteAlwaysFails() throws Exception {
		mayWrite.countDown();
		assertThrows(WorkingFileException.class, () -> writes.write(Kind.DELETE, connection -> {
			delete(connection, "first");
			throw new SQLException("The test lets each try fail.");
		}));

		for (String run : List.of("first", "second", "third")) {
			writes.write(Kind.STEP, connection -> insert(connection, run));
		}

		assertEquals(List.of("first", "second", "third"), runs(writes));
		assertTrue(tries.size() >= 4, "the first try and 1 after each of the 3 writes, but there were " + tries.size());
	}

	/// A reader of the file holds its side file, so SQLite does not cut it. The file has the write of the other run then.
	@Test
	void writeFailsOnlyTheDeleteWhenTheSideFileIsNotCut(@TempDir Path directory) throws Exception {
		String url = "jdbc:sqlite:" + directory.resolve("runs.db");
		try (Connection file = DriverManager.getConnection(url)) {
			WriteThread.execute(file, "PRAGMA journal_mode = WAL");
			WriteThread.execute(file, "PRAGMA busy_timeout = 0");
			WriteThread.execute(file, "CREATE TABLE run (id TEXT)");
			insert(file, "ended");
			try (WriteThread ofTheFile = WriteThread.start(file, held); Connection reader = DriverManager.getConnection(url)) {
				WriteThread.execute(reader, "BEGIN");
				try (var statement = reader.createStatement(); var rows = statement.executeQuery("SELECT id FROM run")) {
					assertTrue(rows.next(), "the reader has the file open");
				}
				RunningCall<Object> delete = waiting(ofTheFile, Kind.DELETE, connection -> delete(connection, "ended"));
				RunningCall<Object> other = waiting(ofTheFile, Kind.STEP, connection -> insert(connection, "other"));
				mayWrite.countDown();

				other.result();
				assertEquals(WorkingFileException.class, delete.failure().getClass(), "the failure of the delete");

				WriteThread.execute(reader, "ROLLBACK");
				runs(ofTheFile);
				assertEquals(List.of("other"), runs(ofTheFile));
				assertEquals(0, Files.size(directory.resolve("runs.db-wal")), "the side file after the second try");
			}
		}
	}

	private static RunningCall<Object> waiting(WriteThread writes, Kind kind, Write write) {
		return RunningCall.start(() -> {
			writes.write(kind, write);
			return null;
		}).untilItWaits();
	}

	private static boolean insert(Connection connection, String run) throws SQLException {
		try (var statement = connection.prepareStatement("INSERT INTO run (id) VALUES (?)")) {
			statement.setString(1, run);
			return statement.executeUpdate() == 1;
		}
	}

	private boolean delete(Connection connection, String run) throws SQLException {
		tries.add(run);
		try (var statement = connection.prepareStatement("DELETE FROM run WHERE id = ?")) {
			statement.setString(1, run);
			statement.executeUpdate();
			return true;
		}
	}

	/// On the thread that writes, because the connection is open in a transaction there.
	private static List<String> runs(WriteThread writes) {
		List<String> found = new CopyOnWriteArrayList<>();
		writes.write(Kind.STEP, connection -> {
			try (var statement = connection.createStatement();
					var rows = statement.executeQuery("SELECT id FROM run ORDER BY rowid")) {
				while (rows.next()) {
					found.add(rows.getString(1));
				}
			}
			return true;
		});
		return List.copyOf(found);
	}

	private void awaitTheTest() {
		try {
			mayWrite.await();
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException("The thread was interrupted before the test let it write.", interrupted);
		}
	}

}
