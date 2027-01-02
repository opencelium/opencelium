package io.opencelium.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.support.EnvironmentPostProcessorsFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import io.opencelium.execution.host.EnvFileEnvironmentPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;

/// The worker reads its configuration in `./config/`, then in `./`, then in its own system directory. On 1 host with core and
/// a worker, the directory of core would give the worker the MongoDB URI.
class SystemDirectoryEnvironmentPostProcessorTest {

	@TempDir
	Path tmp;

	private final Map<String, Object> environmentVariables = new LinkedHashMap<>();

	private final Map<String, Object> arguments = new LinkedHashMap<>();

	private Path workingDir;

	private Path systemDirectory;

	@BeforeEach
	void makeAConfigurationInTheSystemDirectoryOnly() throws IOException {
		workingDir = Files.createDirectory(tmp.resolve("work"));
		systemDirectory = Files.createDirectory(tmp.resolve("system"));
		Files.writeString(systemDirectory.resolve("application.yml"),
				"spring:\n  rabbitmq:\n    password: ${OC_BROKER_PASSWORD}\n");
	}

	@ParameterizedTest
	@ValueSource(strings = { "Linux", "Mac OS X" })
	void postProcessAddsTheSystemDirectoryWhenTheWorkingDirectoryHasNoConfiguration(String osName) {
		assertThat(additionalLocationAfter(processorOn(osName))).contains("optional:file:" + systemDirectory + "/");
	}

	@ParameterizedTest
	@ValueSource(strings = { "config/application.yml", "config/application.properties", "application.yml",
			"application.yaml" })
	void postProcessAddsNothingWhenTheWorkingDirectoryHasAConfiguration(String file) throws IOException {
		Path configuration = workingDir.resolve(file);
		Files.createDirectories(configuration.getParent());
		Files.writeString(configuration, "");

		assertThat(additionalLocationAfter(processorOn("Linux"))).isEmpty();
	}

	/// On Windows, any user can make this folder in the root of the drive.
	@Test
	void postProcessAddsNothingWhenTheHostIsWindows() {
		assertThat(additionalLocationAfter(processorOn("Windows 11"))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "spring.config.location", "spring.config.import" })
	void postProcessAddsNothingWhenAnArgumentGivesALocation(String property) {
		arguments.put(property, "optional:file:" + tmp.resolve("other") + "/");

		assertThat(additionalLocationAfter(processorOn("Linux"))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "SPRING_CONFIG_LOCATION", "SPRING_CONFIG_IMPORT" })
	void postProcessAddsNothingWhenAnEnvironmentVariableGivesALocation(String variable) {
		environmentVariables.put(variable, "optional:file:" + tmp.resolve("other") + "/");

		assertThat(additionalLocationAfter(processorOn("Linux"))).isEmpty();
	}

	@Test
	void postProcessKeepsTheAdditionalLocationWhenAnArgumentGivesIt() {
		arguments.put("spring.config.additional-location", "optional:file:/srv/oc/");

		assertThat(additionalLocationAfter(processorOn("Linux"))).contains("optional:file:/srv/oc/");
	}

	@Test
	void postProcessKeepsTheAdditionalLocationWhenAnEnvironmentVariableGivesIt() {
		environmentVariables.put("SPRING_CONFIG_ADDITIONALLOCATION", "optional:file:/srv/oc/");

		assertThat(additionalLocationAfter(processorOn("Linux"))).contains("optional:file:/srv/oc/");
	}

	@Test
	@EnabledOnOs({ OS.LINUX, OS.MAC })
	void postProcessUsesTheDirectoryOfTheWorkerAndNotTheOneOfCoreWhenTheProcessorIsForThisHost() {
		assertThat(EnvFileEnvironmentPostProcessor.envFile(environment()))
			.as("the env file next to a configuration file in the working directory of this test")
			.isEmpty();

		assertThat(additionalLocationAfter(new SystemDirectoryEnvironmentPostProcessor()))
			.contains("optional:file:/etc/opencelium-worker/");
	}

	/// The list and its order are those of a real start. Only the directories of the processor are those of this test.
	@Test
	void startReadsTheConfigurationAndTheEnvFileOfTheSystemDirectory() throws IOException {
		String password = "Pw-" + UUID.randomUUID();
		Files.writeString(systemDirectory.resolve("opencelium.env"), "OC_BROKER_PASSWORD=" + password + "\n");
		List<EnvironmentPostProcessor> processors = EnvironmentPostProcessorsFactory
			.fromSpringFactories(getClass().getClassLoader())
			.getEnvironmentPostProcessors(Supplier::get, new DefaultBootstrapContext());
		assertThat(processors).as("the processors of a real start")
			.hasAtLeastOneElementOfType(SystemDirectoryEnvironmentPostProcessor.class);
		StandardEnvironment environment = environment();

		for (EnvironmentPostProcessor processor : processors) {
			EnvironmentPostProcessor used = processor instanceof SystemDirectoryEnvironmentPostProcessor
					? processorOn("Linux") : processor;
			used.postProcessEnvironment(environment, new SpringApplication());
		}

		assertThat(environment.getProperty("spring.rabbitmq.password")).isEqualTo(password);
	}

	private SystemDirectoryEnvironmentPostProcessor processorOn(String osName) {
		return new SystemDirectoryEnvironmentPostProcessor(osName, workingDir, systemDirectory);
	}

	private Optional<String> additionalLocationAfter(SystemDirectoryEnvironmentPostProcessor processor) {
		StandardEnvironment environment = environment();
		processor.postProcessEnvironment(environment, new SpringApplication());
		return Optional
			.ofNullable(Binder.get(environment).bind("spring.config.additional-location", String.class).orElse(null));
	}

	private StandardEnvironment environment() {
		var environment = new StandardEnvironment();
		var sources = environment.getPropertySources();
		sources.replace(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
				new MapPropertySource(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME, Map.of()));
		sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, new SystemEnvironmentPropertySource(
				StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables));
		sources.addFirst(new MapPropertySource("commandLineArgs", arguments));
		return environment;
	}

}
