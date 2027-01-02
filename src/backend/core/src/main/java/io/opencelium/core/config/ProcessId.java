package io.opencelium.core.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.host.DataDirectory;

/// The ID of this process, which each run record has from its turn. It stays in the data directory, so that the process
/// finds its runs again after a restart.
public record ProcessId(String value) {

	private static final Log log = LogFactory.getLog(ProcessId.class);

	private static final String FILE_NAME = "process-id";

	public static ProcessId keptIn(DataDirectory dataDirectory) {
		Path file = dataDirectory.path().resolve(FILE_NAME);
		try {
			if (Files.exists(file)) {
				String content = new String(Files.readAllBytes(file), StandardCharsets.US_ASCII);
				if (isAnId(content)) {
					return new ProcessId(content);
				}
				log.warn("The file " + file + " has no valid process ID, so core makes a new one. A run of the earlier ID"
						+ " without saved data now fails only at the end of its longest downtime.");
			}
			ProcessId made = new ProcessId(UUID.randomUUID().toString());
			write(file, made.value());
			return made;
		}
		catch (IOException ex) {
			throw new BootstrapPropertyException(OpenCeliumProperties.DATA_DIR,
					"The file " + file + " is not usable: " + ex, ex);
		}
	}

	private static boolean isAnId(String text) {
		try {
			return UUID.fromString(text).toString().equals(text);
		}
		catch (IllegalArgumentException _) {
			return false;
		}
	}

	/// With 1 move, so that a crash during the write leaves no file with a part of the ID.
	private static void write(Path file, String id) throws IOException {
		Path staged = Files.createTempFile(file.getParent(), FILE_NAME, "");
		Files.writeString(staged, id, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
		Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

}
