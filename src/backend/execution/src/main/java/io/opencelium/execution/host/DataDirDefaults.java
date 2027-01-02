package io.opencelium.execution.host;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public record DataDirDefaults(String osName, Path workingDir, Path linuxSystemDir) {

	/** The default of core. Only core uses this directory, because it holds the master key. */
	public static DataDirDefaults forThisHost() {
		return forThisHost(Path.of("/var/lib/opencelium"));
	}

	public static DataDirDefaults forThisHost(Path linuxSystemDir) {
		return new DataDirDefaults(System.getProperty("os.name", ""), Path.of("").toAbsolutePath(), linuxSystemDir);
	}

	public Path resolve() {
		boolean linux = osName.toLowerCase(Locale.ROOT).startsWith("linux");
		if (linux && Files.isDirectory(linuxSystemDir) && Files.isWritable(linuxSystemDir)) {
			return linuxSystemDir;
		}
		return workingDir.resolve("data");
	}

}
