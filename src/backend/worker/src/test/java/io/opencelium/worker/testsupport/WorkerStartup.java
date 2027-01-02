package io.opencelium.worker.testsupport;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import io.opencelium.startup.DataDirectory;
import io.opencelium.worker.WorkerApplication;

/// Starts the real application in the JVM of the test, as `java -jar` does. No variable of the shell and no configuration file
/// of the working directory or of the system directory counts. Close the returned context.
public final class WorkerStartup {

	/// With a location, the worker looks for no other configuration file on this computer.
	public static final String ONLY_THE_CONFIGURATION_OF_THE_JAR = "spring.config.location=classpath:/";

	private WorkerStartup() {
	}

	public static ConfigurableApplicationContext run(Map<String, String> environmentVariables, Path dataDir,
			String... moreArgs) {
		List<String> args = new ArrayList<>(
				List.of("--" + ONLY_THE_CONFIGURATION_OF_THE_JAR, "--" + DataDirectory.PROPERTY + "=" + dataDir));
		args.addAll(List.of(moreArgs));
		return run(environmentVariables, args);
	}

	/// The files in the directory give each value, as the files in `./config/` do for the jar.
	public static ConfigurableApplicationContext runWithTheFilesIn(Path directory, String... moreArgs) {
		List<String> args = new ArrayList<>(List.of("--" + ONLY_THE_CONFIGURATION_OF_THE_JAR,
				"--spring.config.additional-location=file:" + directory + "/"));
		args.addAll(List.of(moreArgs));
		return run(Map.of(), args);
	}

	private static ConfigurableApplicationContext run(Map<String, String> environmentVariables, List<String> args) {
		var application = new SpringApplication(WorkerApplication.class);
		application.setEnvironment(new FixedVariablesEnvironment(environmentVariables));
		return application.run(args.toArray(String[]::new));
	}

	private static final class FixedVariablesEnvironment extends StandardEnvironment {

		private final Map<String, Object> variables;

		FixedVariablesEnvironment(Map<String, String> variables) {
			this.variables = Map.copyOf(variables);
			getPropertySources().replace(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					new SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, this.variables));
		}

		@Override
		public Map<String, Object> getSystemEnvironment() {
			// The constructor of the superclass asks before the field has its value.
			return variables != null ? variables : Map.of();
		}

	}

}
