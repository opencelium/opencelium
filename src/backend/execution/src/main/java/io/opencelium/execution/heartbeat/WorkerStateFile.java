package io.opencelium.execution.heartbeat;

import java.nio.file.Path;

/// The one owner of the file `worker.state`: each write replaces the full file, so 2 owners would lose a value of the other.
public final class WorkerStateFile {

	public WorkerStateFile(Path dataDirectory) {
		throw new UnsupportedOperationException();
	}

}
