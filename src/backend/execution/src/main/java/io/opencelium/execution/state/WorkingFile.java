package io.opencelium.execution.state;

import java.nio.file.Path;
import java.util.concurrent.ThreadFactory;

public final class WorkingFile implements AutoCloseable {

	private WorkingFile() {
	}

	/// Does its own work on the thread of the caller, so that the caller gets each error. The factory makes only the 1 thread
	/// that writes.
	public static WorkingFile open(Path dataDirectory, ThreadFactory threads) {
		throw new UnsupportedOperationException();
	}

	/// The caller must give encrypted bytes: the file holds them as they are. Returns only after the disk has them.
	public void saveRun(String run, String tenant, byte[] jobMessage) {
		throw new UnsupportedOperationException();
	}

	/// Returns only after the files hold no data of the run.
	public void deleteRun(String run) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void close() {
		throw new UnsupportedOperationException();
	}

}
