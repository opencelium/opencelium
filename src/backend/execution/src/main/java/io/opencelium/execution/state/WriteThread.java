package io.opencelium.execution.state;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/// The 1 thread that writes. The writes that wait go together into 1 transaction, so that they need 1 write of the disk.
final class WriteThread implements AutoCloseable {

	/// A `FORCED` write is on the disk when the call returns. After a `DELETE`, the side file is empty too.
	enum Kind {

		STEP, FORCED, DELETE

	}

	@FunctionalInterface
	interface Write {

		/// `false` when a next part remains. It then comes after the writes that arrived in the meantime.
		boolean apply(Connection connection) throws SQLException;

	}

	private record Waiting(Kind kind, Write write, CompletableFuture<Void> end) {
	}

	private final Connection connection;

	private final Lock lock = new ReentrantLock();

	private final Condition arrived = lock.newCondition();

	private final List<Waiting> waiting = new ArrayList<>();

	/// A caller asks for a delete only 1 time, so the thread keeps a failed one. Only the thread that writes uses this.
	private final List<Write> failedDeletes = new ArrayList<>();

	private boolean closed;

	private final Thread thread;

	private WriteThread(Connection connection, ThreadFactory threads) {
		this.connection = connection;
		this.thread = threads.newThread(this::writeUntilTheClose);
	}

	static WriteThread start(Connection connection, ThreadFactory threads) {
		WriteThread writes = new WriteThread(connection, threads);
		writes.thread.start();
		return writes;
	}

	/// Returns only after the commit of the write. No interrupt ends the wait, because the write then still comes.
	void write(Kind kind, Write write) {
		Waiting next = new Waiting(kind, write, new CompletableFuture<>());
		lock.lock();
		try {
			if (closed) {
				throw new WorkingFileException("The working file is closed.");
			}
			waiting.add(next);
			arrived.signal();
		}
		finally {
			lock.unlock();
		}
		try {
			next.end().join();
		}
		catch (CompletionException failed) {
			throw new WorkingFileException("A write into the working file failed.", failed.getCause());
		}
	}

	/// The writes that wait come first.
	@Override
	public void close() {
		lock.lock();
		try {
			closed = true;
			arrived.signal();
		}
		finally {
			lock.unlock();
		}
		boolean interrupted = false;
		while (thread.isAlive()) {
			try {
				thread.join();
			}
			catch (InterruptedException _) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	/// The side file holds the pages from before a delete until SQLite cuts it.
	static void cutTheSideFile(Connection connection) throws SQLException {
		try (Statement statement = connection.createStatement();
				ResultSet result = statement.executeQuery("PRAGMA wal_checkpoint(TRUNCATE)")) {
			if (!result.next() || result.getInt(1) != 0) {
				throw new SQLException("SQLite did not cut the side file.");
			}
		}
	}

	static void execute(Connection connection, String sql) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private void writeUntilTheClose() {
		List<Waiting> batch = List.of();
		try {
			while (true) {
				try {
					batch = nextBatch();
					if (batch.isEmpty()) {
						return;
					}
					if (writeTogether(batch)) {
						failedDeletes.removeIf(this::writeAlone);
					}
					// Each call of it has its end or waits again.
					batch = List.of();
				}
				catch (RuntimeException | Error failure) {
					// For example no memory: the runs need the thread also after that.
					for (Waiting call : batch) {
						fail(call, failure);
					}
					rollBack();
					batch = List.of();
				}
			}
		}
		finally {
			// The last resort, so that no call waits without an end.
			endAll(batch);
		}
	}

	/// Empty only after the close.
	private List<Waiting> nextBatch() {
		lock.lock();
		try {
			while (waiting.isEmpty() && !closed) {
				arrived.awaitUninterruptibly();
			}
			List<Waiting> batch = List.copyOf(waiting);
			waiting.clear();
			return batch;
		}
		finally {
			lock.unlock();
		}
	}

	/// `false` after a failure, also when only the deletes failed.
	private boolean writeTogether(List<Waiting> batch) {
		List<Waiting> done = new ArrayList<>(batch.size());
		List<Waiting> unfinished = new ArrayList<>();
		try {
			// Only FULL forces the commit to the disk. SQLite refuses a change of it in a transaction.
			execute(connection, batch.stream().anyMatch(next -> next.kind() == Kind.FORCED)
					? "PRAGMA synchronous = FULL" : "PRAGMA synchronous = NORMAL");
			execute(connection, "BEGIN");
			for (Waiting next : batch) {
				(next.write().apply(connection) ? done : unfinished).add(next);
			}
			execute(connection, "COMMIT");
		}
		catch (SQLException | RuntimeException | Error failure) {
			batch.forEach(call -> fail(call, failure));
			rollBack();
			return false;
		}
		// The file has these writes now, so a failure of the cut below is a failure of the deletes only.
		done.stream().filter(call -> call.kind() != Kind.DELETE).forEach(call -> call.end().complete(null));
		queueAgain(unfinished);
		if (done.stream().anyMatch(call -> call.kind() == Kind.DELETE)) {
			try {
				cutTheSideFile(connection);
			}
			catch (SQLException | RuntimeException | Error failure) {
				done.forEach(call -> fail(call, failure));
				return false;
			}
			done.forEach(call -> call.end().complete(null));
		}
		return true;
	}

	private void queueAgain(List<Waiting> unfinished) {
		lock.lock();
		try {
			waiting.addAll(unfinished);
		}
		finally {
			lock.unlock();
		}
	}

	/// Does nothing for a call that has its end already.
	private void fail(Waiting call, Throwable failure) {
		if (call.end().completeExceptionally(failure) && call.kind() == Kind.DELETE) {
			failedDeletes.add(call.write());
		}
	}

	/// In transactions of its own, so that a delete that always fails never fails the write of another run. `true` when
	/// the files hold no data of it. At least 1 part each time, so that a busy file does not stop the delete.
	private boolean writeAlone(Write delete) {
		if (isClosed()) {
			return false;
		}
		try {
			boolean complete;
			do {
				execute(connection, "BEGIN");
				complete = delete.apply(connection);
				execute(connection, "COMMIT");
			}
			while (!complete && !hasOtherWork());
			if (complete) {
				cutTheSideFile(connection);
			}
			return complete;
		}
		catch (SQLException | RuntimeException | Error failure) {
			// No log: the caller of the first try got its failure.
			rollBack();
			return false;
		}
	}

	private boolean isClosed() {
		lock.lock();
		try {
			return closed;
		}
		finally {
			lock.unlock();
		}
	}

	private boolean hasOtherWork() {
		lock.lock();
		try {
			return closed || !waiting.isEmpty();
		}
		finally {
			lock.unlock();
		}
	}

	private void rollBack() {
		try {
			execute(connection, "ROLLBACK");
		}
		catch (SQLException _) {
			// SQLite ends the transaction itself after some errors, for example on a full disk.
		}
	}

	private void endAll(List<Waiting> batch) {
		List<Waiting> open = new ArrayList<>(batch);
		lock.lock();
		try {
			closed = true;
			open.addAll(waiting);
			waiting.clear();
		}
		finally {
			lock.unlock();
		}
		open.forEach(call -> call.end()
			.completeExceptionally(new WorkingFileException("The thread that writes ended.")));
	}

}
