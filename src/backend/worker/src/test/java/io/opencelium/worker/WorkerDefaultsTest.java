package io.opencelium.worker;

import java.io.UncheckedIOException;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.host.DataDirDefaults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class WorkerDefaultsTest {

	@TempDir
	Path tmp;

	private final MockEnvironment environment = new MockEnvironment();

	@Test
	void postProcessGivesEachDefaultWhenOnlyTheHostIsSet() {
		environment.setProperty("spring.rabbitmq.host", "rabbit.internal");

		postProcess();

		assertThat(environment.getProperty("opencelium.worker.name")).isEqualTo("host-1");
		assertThat(environment.getProperty("opencelium.data-dir")).isEqualTo(tmp.resolve("data").toString());
		assertThat(environment.getProperty("spring.rabbitmq.ssl.enabled")).isEqualTo("true");
		assertThat(environment.getProperty("spring.rabbitmq.port")).isEqualTo("5671");
		assertThat(environment.getProperty("spring.rabbitmq.virtual-host")).isEqualTo("/");
	}

	@Test
	void postProcessGivesNoDefaultWhenAPropertyHasNone() {
		postProcess();

		assertThat(environment.containsProperty("spring.rabbitmq.host")).as("the host").isFalse();
		assertThat(environment.containsProperty("spring.rabbitmq.username")).as("the username").isFalse();
		assertThat(environment.containsProperty("spring.rabbitmq.password")).as("the password").isFalse();
		assertThat(environment.containsProperty("opencelium.worker.broker-ca-certificate-file")).as("the CA certificate")
			.isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "false", "off" })
	void postProcessGivesPort5672WhenTlsIsOff(String off, CapturedOutput output) {
		environment.setProperty("spring.rabbitmq.ssl.enabled", off);

		postProcess();

		assertThat(environment.getProperty("spring.rabbitmq.port")).isEqualTo("5672");
		assertThat(output).containsOnlyOnce("spring.rabbitmq.port = 5672 (default)");
	}

	@Test
	void postProcessLogsEachDefaultWhenItAppliesOne(CapturedOutput output) {
		postProcess();

		assertThat(output).containsOnlyOnce("opencelium.worker.name = host-1 (default)")
			.containsOnlyOnce("opencelium.data-dir = " + tmp.resolve("data") + " (default)")
			.containsOnlyOnce("spring.rabbitmq.ssl.enabled = true (default)")
			.containsOnlyOnce("spring.rabbitmq.port = 5671 (default)")
			.containsOnlyOnce("spring.rabbitmq.virtual-host = / (default)");
	}

	@Test
	void postProcessKeepsEachValueAndLogsNoDefaultWhenEachPropertyIsSet(CapturedOutput output) {
		environment.setProperty("opencelium.worker.name", "worker-1");
		environment.setProperty("opencelium.data-dir", "/srv/oc-worker");
		environment.setProperty("spring.rabbitmq.ssl.enabled", "true");
		environment.setProperty("spring.rabbitmq.port", "5673");
		environment.setProperty("spring.rabbitmq.virtual-host", "oc");

		postProcess();

		assertThat(environment.getProperty("opencelium.worker.name")).isEqualTo("worker-1");
		assertThat(environment.getProperty("opencelium.data-dir")).isEqualTo("/srv/oc-worker");
		assertThat(environment.getProperty("spring.rabbitmq.port")).isEqualTo("5673");
		assertThat(environment.getProperty("spring.rabbitmq.virtual-host")).isEqualTo("oc");
		assertThat(output).doesNotContain("(default)");
	}

	@Test
	void postProcessKeepsTheValueWhenAnEnvironmentVariableGivesIt(CapturedOutput output) {
		environment.getPropertySources()
			.addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					Map.of("SPRING_RABBITMQ_VIRTUALHOST", "oc", "SPRING_RABBITMQ_SSL_ENABLED", "false")));

		postProcess();

		assertThat(environment.containsProperty("spring.rabbitmq.virtual-host")).as("a default of the virtual host")
			.isFalse();
		assertThat(environment.getProperty("spring.rabbitmq.port")).isEqualTo("5672");
		assertThat(output).doesNotContain("spring.rabbitmq.virtual-host = ").doesNotContain("spring.rabbitmq.ssl.enabled = ");
	}

	@Test
	void postProcessNamesTheWorkerNameWhenJavaFindsNoHostName() {
		assertThatThrownBy(() -> postProcess(WorkerDefaultsTest::noHostName)).isInstanceOfSatisfying(
				BootstrapPropertyException.class,
				failure -> assertThat(failure.propertyName()).isEqualTo("opencelium.worker.name"));
	}

	@Test
	void postProcessKeepsTheWorkerNameWhenJavaFindsNoHostName() {
		environment.setProperty("opencelium.worker.name", "worker-1");

		postProcess(WorkerDefaultsTest::noHostName);

		assertThat(environment.getProperty("opencelium.worker.name")).isEqualTo("worker-1");
		assertThat(environment.getProperty("spring.rabbitmq.virtual-host")).isEqualTo("/");
	}

	/// On 1 host with core, the directory of core would give the worker the master key.
	@Test
	void dataDirDefaultsOfThisHostNameTheDirectoryOfTheWorker() {
		assertThat(WorkerDefaults.dataDirDefaultsOfThisHost().linuxSystemDir())
			.isEqualTo(Path.of("/var/lib/opencelium-worker"));
	}

	private static String noHostName() {
		throw new UncheckedIOException(new UnknownHostException("host-1: Name or service not known"));
	}

	private void postProcess() {
		postProcess(() -> "host-1");
	}

	private void postProcess(Supplier<String> hostName) {
		var dataDirDefaults = new DataDirDefaults("Mac OS X", tmp, tmp.resolve("unused"));
		// Supplier::get as the DeferredLogFactory writes each line at once.
		new WorkerDefaults(Supplier::get, dataDirDefaults, hostName).postProcessEnvironment(environment,
				new SpringApplication());
	}

}
