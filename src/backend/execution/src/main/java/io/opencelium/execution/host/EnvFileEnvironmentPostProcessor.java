package io.opencelium.execution.host;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

public final class EnvFileEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	public static final String FILE_NAME = "opencelium.env";

	/** With this suffix, Boot applies the name rules of environment variables to the entries. */
	public static final String PROPERTY_SOURCE_NAME = "openceliumEnvFile-systemEnvironment";

	public static final List<String> CONFIGURATION_FILE_NAMES = List.of("application.yml", "application.yaml",
			"application.properties");

	private static final String LOCATION_PROPERTY = "spring.config.location";

	private static final String ADDITIONAL_LOCATION_PROPERTY = "spring.config.additional-location";

	/** Highest priority first, in contrast to the 2 properties, whose last location comes first. */
	private static final List<String> DEFAULT_LOCATIONS = List.of("./config/", "./");

	/** The properties with which the user names the configuration, so that no system directory is searched. */
	public static final List<String> LOCATION_PROPERTIES = List.of(LOCATION_PROPERTY, ADDITIONAL_LOCATION_PROPERTY,
			"spring.config.import");

	private static final String OPTIONAL_PREFIX = "optional:";

	private static final String FILE_PREFIX = "file:";

	private static final String CLASSPATH_PREFIX = "classpath:";

	private final Path workingDir;

	public EnvFileEnvironmentPostProcessor() {
		this(Path.of("").toAbsolutePath());
	}

	EnvFileEnvironmentPostProcessor(Path workingDir) {
		this.workingDir = workingDir;
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		Optional<Path> file = envFile(environment, workingDir).filter(Files::exists);
		if (file.isEmpty()) {
			return;
		}
		Map<String, Object> entries = new LinkedHashMap<>(EnvFileReader.read(file.get()));
		var source = new SystemEnvironmentPropertySource(PROPERTY_SOURCE_NAME, entries);
		MutablePropertySources sources = environment.getPropertySources();
		String processVariables = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
		if (sources.contains(processVariables)) {
			sources.addAfter(processVariables, source);
		}
		else {
			sources.addLast(source);
		}
	}

	@Override
	public int getOrder() {
		// After the configuration files, so that the env file cannot move them, and before the defaults.
		return ConfigDataEnvironmentPostProcessor.ORDER + 1;
	}

	/**
	 * Not on Windows: there a folder such as {@code /etc/opencelium} is one that any user can make in the root of the
	 * drive, so a file in it could come from another user.
	 */
	public static boolean hasSystemDirectory(String osName) {
		String os = osName.toLowerCase(Locale.ROOT);
		return os.startsWith("linux") || os.startsWith("mac");
	}

	public static Optional<Path> envFile(Environment environment) {
		return envFile(environment, Path.of("").toAbsolutePath());
	}

	/**
	 * As Boot does: {@code additional-location} comes before {@code location}, which replaces the locations of Boot,
	 * and the last location of a list comes first.
	 */
	public static Optional<Path> envFile(Environment environment, Path workingDir) {
		Binder binder = Binder.get(environment);
		List<String> candidates = new ArrayList<>(locations(binder, ADDITIONAL_LOCATION_PROPERTY).reversed());
		List<String> named = locations(binder, LOCATION_PROPERTY);
		candidates.addAll(named.isEmpty() ? DEFAULT_LOCATIONS : named.reversed());
		for (String location : candidates) {
			Optional<Path> configuration = configurationFile(location, workingDir);
			if (configuration.isPresent()) {
				return Optional.of(configuration.get().resolveSibling(FILE_NAME));
			}
		}
		return Optional.empty();
	}

	private static List<String> locations(Binder binder, String property) {
		return binder.bind(property, String[].class).map(Arrays::asList).orElse(List.of()).stream()
				.map(String::strip).filter(location -> !location.isEmpty()).toList();
	}

	private static Optional<Path> configurationFile(String location, Path workingDir) {
		String path = location.startsWith(OPTIONAL_PREFIX) ? location.substring(OPTIONAL_PREFIX.length()) : location;
		if (path.startsWith(CLASSPATH_PREFIX) || path.contains("*")) {
			return Optional.empty();
		}
		if (path.startsWith(FILE_PREFIX)) {
			path = path.substring(FILE_PREFIX.length());
		}
		Path resolved = workingDir.resolve(path).normalize();
		if (!path.endsWith("/") && !path.endsWith(File.separator)) {
			return Files.isRegularFile(resolved) ? Optional.of(resolved) : Optional.empty();
		}
		return CONFIGURATION_FILE_NAMES.stream().map(resolved::resolve).filter(Files::isRegularFile).findFirst();
	}

}
