package io.opencelium.worker;

import java.nio.file.Path;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import io.opencelium.execution.host.EnvFileEnvironmentPostProcessor;

/// The system directory of the worker is not the one of core: on 1 host, a worker must not read the files of core.
final class SystemDirectoryEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	private final String osName;

	private final Path workingDir;

	private final Path systemDirectory;

	public SystemDirectoryEnvironmentPostProcessor() {
		this(System.getProperty("os.name", ""), Path.of("").toAbsolutePath(), Path.of("/etc/opencelium-worker"));
	}

	SystemDirectoryEnvironmentPostProcessor(String osName, Path workingDir, Path systemDirectory) {
		this.osName = osName;
		this.workingDir = workingDir;
		this.systemDirectory = systemDirectory;
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		Binder binder = Binder.get(environment);
		if (EnvFileEnvironmentPostProcessor.hasSystemDirectory(osName)
				&& EnvFileEnvironmentPostProcessor.LOCATION_PROPERTIES.stream()
					.noneMatch(property -> binder.bind(property, String[].class).isBound())
				// Without a location, an empty result means that neither ./config/ nor ./ has a configuration file.
				&& EnvFileEnvironmentPostProcessor.envFile(environment, workingDir).isEmpty()) {
			environment.getPropertySources()
				.addLast(new MapPropertySource("openceliumSystemDirectory",
						Map.of("spring.config.additional-location", "optional:file:" + systemDirectory + "/")));
		}
	}

	@Override
	public int getOrder() {
		// Before Boot reads the configuration files.
		return ConfigDataEnvironmentPostProcessor.ORDER - 1;
	}

}
