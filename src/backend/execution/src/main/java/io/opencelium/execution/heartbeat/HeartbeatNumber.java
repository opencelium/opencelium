package io.opencelium.execution.heartbeat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;

import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.host.PrivateFiles;

/// Core ignores a heartbeat whose number is not higher than the last one of the worker, also after a restart.
public final class HeartbeatNumber {

	private static final String FILE_NAME = "worker.state";

	private final Path file;

	private final Clock clock;

	private long last;

	public HeartbeatNumber(Path dataDirectory, Clock clock) {
		this.file = dataDirectory.resolve(FILE_NAME);
		this.clock = clock;
		this.last = lastIn(file);
	}

	public long next() {
		long next = Math.max(clock.millis(), last + 1);
		try {
			// Before the send, so that no later start gives this number again.
			PrivateFiles.replace(file, (next + "\n").getBytes(StandardCharsets.US_ASCII));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		last = next;
		return next;
	}

	private static long lastIn(Path file) {
		if (Files.notExists(file)) {
			return 0;
		}
		try {
			return Long.parseLong(Files.readString(file).strip());
		}
		catch (IOException | NumberFormatException ex) {
			// Without the cause: the text of a NumberFormatException holds the content of the file.
			throw new BootstrapPropertyException(DataDirectory.PROPERTY,
					"The file " + file + " with the last heartbeat number cannot be read, or it holds no number.",
					"Give the system user of the worker access to the file. Delete a damaged file: the number then comes"
							+ " from the clock of this host, which must not be behind, else core ignores the worker.",
					null);
		}
	}

}
