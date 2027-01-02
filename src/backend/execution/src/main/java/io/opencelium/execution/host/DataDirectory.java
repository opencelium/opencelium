package io.opencelium.execution.host;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class DataDirectory {

	public static final String PROPERTY = "opencelium.data-dir";

	private final Path path;

	private DataDirectory(Path path) {
		this.path = path;
	}

	public static DataDirectory prepare(Path dir) {
		try {
			Files.createDirectories(dir);
		}
		catch (IOException ex) {
			throw new BootstrapPropertyException(PROPERTY,
					"Data directory " + dir + " cannot be created: " + ex, ex);
		}
		if (!Files.isWritable(dir)) {
			throw new BootstrapPropertyException(PROPERTY,
					"Data directory " + dir + " is not writable by this user.");
		}
		return new DataDirectory(dir);
	}

	public Path path() {
		return path;
	}

	@Override
	public String toString() {
		return path.toString();
	}

}
