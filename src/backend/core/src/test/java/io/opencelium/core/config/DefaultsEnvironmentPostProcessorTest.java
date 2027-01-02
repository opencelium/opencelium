package io.opencelium.core.config;

import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import io.opencelium.execution.host.DataDirDefaults;

import static io.opencelium.core.config.BootstrapProperties.MONGODB_HOST;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_URI;
import static io.opencelium.core.config.BootstrapProperties.MONGODB_USERNAME;
import static io.opencelium.core.config.OpenCeliumProperties.DATA_DIR;
import static io.opencelium.core.config.OpenCeliumProperties.DEPLOYMENT_MODE;
import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class DefaultsEnvironmentPostProcessorTest {

	/** Spring owns the property; the log pattern of the console and of the log file contain its value. */
	private static final String LOG_CORRELATION_PATTERN = "logging.pattern.correlation";

	@TempDir
	Path tmp;

	private final MockEnvironment environment = new MockEnvironment();

	@Test
	void emptyConfigurationGetsAllDocumentedDefaults() {
		postProcess();

		assertThat(environment.getProperty("opencelium.deployment-mode")).isEqualTo("self-host");
		assertThat(environment.getProperty("opencelium.data-dir")).isEqualTo(tmp.resolve("data").toString());
		assertThat(environment.getProperty("spring.mongodb.uri")).isEqualTo("mongodb://localhost:27017/opencelium");
	}

	@Test
	void defaultsHaveLowestPriority() {
		postProcess();

		PropertySource<?> last = environment.getPropertySources().stream().reduce((a, b) -> b).orElseThrow();
		assertThat(last.getName()).isEqualTo(DefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
	}

	@Test
	void logsOneDefaultLinePerAppliedDefault(CapturedOutput output) {
		postProcess();

		assertThat(output).containsOnlyOnce("opencelium.deployment-mode = self-host (default)");
		assertThat(output).containsOnlyOnce("opencelium.data-dir = " + tmp.resolve("data") + " (default)");
		assertThat(output).containsOnlyOnce("spring.mongodb.uri = mongodb://localhost:27017/opencelium (default)");
	}

	@Test
	void cloudModeGetsNoMongoDefault(CapturedOutput output) {
		environment.setProperty(DEPLOYMENT_MODE, "cloud");

		postProcess();

		assertThat(environment.containsProperty("spring.mongodb.uri")).isFalse();
		assertThat(output).doesNotContain("opencelium.deployment-mode = ");
	}

	@Test
	void invalidModeGetsNoMongoDefaultSoOnlyTheModeIsReported() {
		environment.setProperty(DEPLOYMENT_MODE, "hybrid");

		postProcess();

		assertThat(environment.containsProperty("spring.mongodb.uri")).isFalse();
	}

	@Test
	void applyDefaultsGivesTheSelfHostLogPatternWhenTheModeIsSelfHost(CapturedOutput output) {
		postProcess();

		// A line without a bound tenant names the 1 tenant of the installation, also a line of the start.
		assertThat(environment.getProperty(LOG_CORRELATION_PATTERN)).isEqualTo("[%X{tenant:-self-host-tenant}] ");
		assertThat(output).containsOnlyOnce(LOG_CORRELATION_PATTERN + " = [%X{tenant:-self-host-tenant}]  (default)");
	}

	@Test
	void applyDefaultsGivesTheCloudLogPatternWhenTheModeIsCloud(CapturedOutput output) {
		environment.setProperty(DEPLOYMENT_MODE, "cloud");

		postProcess();

		// A line without a bound tenant names no tenant: the start and the threads of the engine run for none.
		assertThat(environment.getProperty(LOG_CORRELATION_PATTERN)).isEqualTo("[%X{tenant:--}] ");
		assertThat(output).containsOnlyOnce(LOG_CORRELATION_PATTERN + " = [%X{tenant:--}]  (default)");
	}

	@Test
	void applyDefaultsKeepsTheLogPatternWhenTheOperatorSetsOne(CapturedOutput output) {
		environment.setProperty(LOG_CORRELATION_PATTERN, "<%X{tenant}> ");

		postProcess();

		assertThat(environment.getProperty(LOG_CORRELATION_PATTERN)).isEqualTo("<%X{tenant}> ");
		assertThat(output).doesNotContain(LOG_CORRELATION_PATTERN + " = ");
	}

	@Test
	void explicitValuesAreNeitherOverriddenNorLogged(CapturedOutput output) {
		environment.setProperty(DEPLOYMENT_MODE, "self-host");
		environment.setProperty(DATA_DIR, "/srv/oc");
		environment.setProperty(MONGODB_URI, "mongodb://db.example:27017/oc");
		environment.setProperty(LOG_CORRELATION_PATTERN, "[%X{tenant}] ");

		postProcess();

		assertThat(environment.getProperty("spring.mongodb.uri")).isEqualTo("mongodb://db.example:27017/oc");
		assertThat(environment.getPropertySources().contains(DefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isFalse();
		assertThat(output).doesNotContain("(default)");
	}

	@Test
	void explicitMongoHostSuppressesTheUriDefault() {
		environment.setProperty(MONGODB_HOST, "db.example");

		postProcess();

		assertThat(environment.containsProperty("spring.mongodb.uri")).isFalse();
	}

	@Test
	void anyHostStyleMongoPropertySuppressesTheUriDefault() {
		environment.setProperty(MONGODB_USERNAME, "oc");

		postProcess();

		assertThat(environment.containsProperty("spring.mongodb.uri")).isFalse();
	}

	@Test
	void relaxedEnvironmentVariableNameCountsAsSet() {
		environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
				"systemEnvironment", Map.of("OPENCELIUM_DEPLOYMENTMODE", "cloud")));

		postProcess();

		assertThat(environment.containsProperty("spring.mongodb.uri")).isFalse();
	}

	@Test
	void bootThreePropertyNameIsIgnoredWithAHint(CapturedOutput output) {
		environment.setProperty("spring.data.mongodb.uri", "mongodb://db.example:27017/oc");

		postProcess();

		assertThat(environment.getProperty("spring.mongodb.uri")).isEqualTo("mongodb://localhost:27017/opencelium");
		assertThat(output).contains("WARN").contains("spring.data.mongodb.uri").contains("did you mean spring.mongodb.uri");
	}

	private void postProcess() {
		var dataDirDefaults = new DataDirDefaults("Mac OS X", tmp, tmp.resolve("unused"));
		// Supplier::get as DeferredLogFactory: log immediately instead of deferring until logging is set up.
		new DefaultsEnvironmentPostProcessor(Supplier::get, dataDirDefaults)
				.postProcessEnvironment(environment, new SpringApplication());
	}

}
