package io.opencelium.core.setup.files;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import io.opencelium.execution.host.EnvFileEnvironmentPostProcessor;

public final class ConfigLocations {

	static final String CONFIG_DIRECTORY = "config";

	static final Path SYSTEM_DIRECTORY = Path.of("/etc/opencelium");

	static final String YML_FILE_NAME = "application.yml";

	static final String ENV_FILE_NAME = EnvFileEnvironmentPostProcessor.FILE_NAME;

	static final List<String> FILE_NAMES = EnvFileEnvironmentPostProcessor.CONFIGURATION_FILE_NAMES;

	private final Path workingDir;

	private final Optional<Path> systemDir;

	public ConfigLocations(Path workingDir, Path systemDir) {
		this(workingDir, Optional.of(Objects.requireNonNull(systemDir, "systemDir")));
	}

	private ConfigLocations(Path workingDir, Optional<Path> systemDir) {
		this.workingDir = Objects.requireNonNull(workingDir, "workingDir");
		this.systemDir = systemDir;
	}

	public static ConfigLocations forThisHost() {
		return forHost(System.getProperty("os.name", ""), Path.of("").toAbsolutePath(), SYSTEM_DIRECTORY);
	}

	/**
	 * Without the system directory on Windows: there {@code /etc/opencelium} is a folder that any user can make in the
	 * root of the drive, so a file in it could come from another user.
	 */
	static ConfigLocations forHost(String osName, Path workingDir, Path systemDir) {
		String os = osName.toLowerCase(Locale.ROOT);
		boolean rootOwnedEtc = os.startsWith("linux") || os.startsWith("mac");
		return new ConfigLocations(workingDir, rootOwnedEtc ? Optional.of(systemDir) : Optional.empty());
	}

	public Optional<Path> find() {
		List<Path> directories = new ArrayList<>(List.of(workingDir.resolve(CONFIG_DIRECTORY), workingDir));
		systemDir.ifPresent(directories::add);
		for (Path directory : directories) {
			for (String name : FILE_NAMES) {
				Path file = directory.resolve(name);
				if (Files.isRegularFile(file)) {
					return Optional.of(file);
				}
			}
		}
		return Optional.empty();
	}

	public Path writeDirectory() {
		return workingDir.resolve(CONFIG_DIRECTORY);
	}

	public Path ymlFile() {
		return writeDirectory().resolve(YML_FILE_NAME);
	}

	public Path envFile() {
		return writeDirectory().resolve(ENV_FILE_NAME);
	}

	public boolean isSystemLocation(Path file) {
		return systemDir.map(file::startsWith).orElse(false);
	}

}
