package io.opencelium.execution.secrets;

import java.nio.file.Path;

public final class WorkerKeyFile {

	private final Path dataDirectory;

	public WorkerKeyFile(Path dataDirectory) {
		this.dataDirectory = dataDirectory;
	}

	public WorkerKeys loadOrCreate() {
		throw new UnsupportedOperationException();
	}

}
