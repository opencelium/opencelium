package io.opencelium.execution.heartbeat;

import java.nio.file.Path;
import java.time.Clock;

public final class HeartbeatNumber {

	private final Path dataDirectory;

	private final Clock clock;

	public HeartbeatNumber(Path dataDirectory, Clock clock) {
		this.dataDirectory = dataDirectory;
		this.clock = clock;
	}

	public long next() {
		throw new UnsupportedOperationException();
	}

}
