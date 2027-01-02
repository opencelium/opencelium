package io.opencelium.worker;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.util.ClassUtils;
import org.springframework.web.context.WebApplicationContext;

import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.EnvFileException;
import io.opencelium.worker.testsupport.WithoutABroker;
import io.opencelium.worker.testsupport.WorkerSetupRun;
import io.opencelium.worker.testsupport.WorkerStartup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

/// The start of the worker as `java -jar` does it, without a RabbitMQ: nothing listens at the address of the broker.
@ExtendWith(OutputCaptureExtension.class)
class WorkerStartTest {

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(30);

	@TempDir
	Path tmp;

	@Test
	void startStopsAndNamesThePropertyWhenNoBrokerHostIsSet(CapturedOutput output) {
		assertStopsAndNames("spring.rabbitmq.host", output, () -> WorkerStartup.run(Map.of(), dataDir()).close());
	}

	@Test
	void startStopsAndNamesTheBrokerHostWithoutAQuestionWhenTheLauncherHasNoTerminalAndNoConfiguration(
			CapturedOutput output) {
		WorkerSetupRun jar = new WorkerSetupRun(tmp).withoutATerminal();

		assertStopsAndNames("spring.rabbitmq.host", output,
				() -> jar.launch(arguments -> WorkerStartup.run(Map.of(), dataDir(), arguments).close()));

		assertThat(jar.screen()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "spring.rabbitmq.ssl.validate-server-certificate", "spring.rabbitmq.ssl.verify-hostname" })
	void startStopsAndNamesThePropertyWhenItStopsTheCheckOfTheCertificate(String property, CapturedOutput output) {
		assertStopsAndNames(property, output, () -> start(Map.of(), "--" + property + "=false").close());
	}

	@Test
	void startStopsAndNamesThePropertyWhenTheValueOfTlsIsNotATruthValue(CapturedOutput output) {
		assertStopsAndNames("spring.rabbitmq.ssl.enabled", output,
				() -> start(Map.of(), "--spring.rabbitmq.ssl.enabled=flase").close());
	}

	/// The default of the port depends on TLS, so the start reads the bad value before the other properties.
	@Test
	void startStopsAndNamesThePropertyOfTlsWhenItsValueIsNotATruthValueAndNoPortIsSet(CapturedOutput output) {
		assertStopsAndNames("spring.rabbitmq.ssl.enabled", output, () -> WorkerStartup
			.run(Map.of(), dataDir(), "--" + WithoutABroker.HOST, "--spring.rabbitmq.ssl.enabled=flase")
			.close());
	}

	@Test
	void startStopsAndNamesThePropertyWhenTheDataDirectoryIsAFile(CapturedOutput output) throws IOException {
		Path file = Files.createFile(tmp.resolve("file"));

		assertStopsAndNames("opencelium.data-dir", output,
				() -> WorkerStartup.run(Map.of(), file, "--" + WithoutABroker.HOST, "--" + WithoutABroker.PORT).close());
	}

	@Test
	void startStopsAndAdvisesAccessOrABackupWhenTheKeyFileIsDamaged(CapturedOutput output) throws IOException {
		Path keyFile = Files.createFile(Files.createDirectory(dataDir()).resolve("worker.keys"));

		assertStopsAndNames("opencelium.data-dir", output, () -> start(Map.of()).close());

		assertThat(output).contains("The key file " + keyFile + " of the worker is damaged.",
				"Give the system user of the worker access to the file, or restore the file from a backup. With a new data"
						+ " directory, the worker makes new keys: it is then a new worker, which an admin must add.");
	}

	@Test
	void startStopsAndSaysWhatADeletedFileCostsWhenTheStateOfTheWorkerIsDamaged(CapturedOutput output) throws IOException {
		Path stateFile = Files.writeString(Files.createDirectory(dataDir()).resolve("worker.state"), "no number");

		assertStopsAndNames("opencelium.data-dir", output, () -> start(Map.of()).close());

		assertThat(output).contains(
				"The file " + stateFile + " with the last heartbeat number and the public key of core cannot be read, or it is"
						+ " damaged.",
				"Give the system user of the worker access to the file. Delete a damaged file: the number then comes from"
						+ " the clock of this host, which must not be behind, else core ignores the worker."
						+ " The worker also keeps the next public key that a core sends.");
	}

	@Test
	void startLogsTheHostNameAndThePortOfTlsAsDefaultsWhenOnlyTheBrokerHostIsSet(CapturedOutput output)
			throws IOException {
		String hostName = InetAddress.getLocalHost().getHostName();

		WorkerStartup.run(Map.of(), dataDir(), "--" + WithoutABroker.HOST).close();

		assertThat(output).containsOnlyOnce("opencelium.worker.name = " + hostName + " (default)")
			.containsOnlyOnce("spring.rabbitmq.port = 5671 (default)")
			.doesNotContain("opencelium.data-dir = ");
	}

	@Test
	void startTakesAValueOfTheEnvFileBeforeTheDefaultAndResolvesAPlaceholderOfTheYmlFile(CapturedOutput output)
			throws IOException {
		Path configuration = configuration("spring:\n  rabbitmq:\n    host: ${OC_BROKER_HOST}\n    port: 1\n",
				"# header\nOC_BROKER_HOST=127.0.0.1\nOPENCELIUM_WORKER_NAME=worker-7\n");

		try (var worker = WorkerStartup.run(Map.of(), dataDir(), locationOf(configuration))) {
			assertThat(worker.getEnvironment().getProperty("spring.rabbitmq.host")).isEqualTo("127.0.0.1");
			assertThat(worker.getEnvironment().getProperty("opencelium.worker.name")).isEqualTo("worker-7");
		}
		assertThat(output).contains("spring.rabbitmq.virtual-host = / (default)").doesNotContain("opencelium.worker.name = ");
	}

	/// The setup writes such a file when the environment gives each value. Spring Boot reads it as a property without a name.
	@Test
	void startReadsTheEnvironmentWhenTheYmlFileHasNoValue() throws IOException {
		Path configuration = configuration("# Written by the setup\n{}\n", "# no entry\n");

		try (var worker = start(Map.of("OPENCELIUM_WORKER_NAME", "worker-7"), locationOf(configuration))) {
			assertThat(worker.getEnvironment().getProperty("opencelium.worker.name")).isEqualTo("worker-7");
		}
	}

	@Test
	void startStopsAndNamesTheLineWithoutItsValueWhenTheEnvFileHasABadLine(CapturedOutput output) throws IOException {
		String value = "Value-" + UUID.randomUUID();
		Path configuration = configuration("", "# header\nexport OC_BROKER_PASSWORD=" + value + "\n");

		assertThatThrownBy(() -> start(Map.of(), locationOf(configuration)).close()).isInstanceOf(EnvFileException.class);

		assertThat(output).contains("APPLICATION FAILED TO START")
			.contains(configuration.resolve("opencelium.env") + ", line 2")
			.doesNotContain(value);
	}

	/// The addresses of Spring can hold a login, so the warning must not show the value.
	@Test
	void startWarnsAboutEachOtherPropertyOfRabbitMqWithoutItsValue(CapturedOutput output) {
		String password = "Pw-" + UUID.randomUUID();
		var variables = Map.of("SPRING_RABBITMQ_ADDRESSES", "amqp://worker:" + password + "@rabbit.internal",
				"SPRING_RABBITMQ_USERNAME", "worker");

		start(variables, "--spring.rabbitmq.listener.simple.prefetch=7", "--spring.rabbitmq.virtual-host=/").close();

		assertThat(namesIn(warningsOf(output))).contains("SPRING_RABBITMQ_LISTENER_SIMPLE_PREFETCH")
			.contains("SPRING_RABBITMQ_ADDRESSES")
			.doesNotContain("SPRING_RABBITMQ_USERNAME")
			.doesNotContain("SPRING_RABBITMQ_VIRTUAL_HOST");
		assertThat(output).doesNotContain(password);
	}

	@Test
	void startOpensNoPortWhenAServerPortIsSet() throws IOException {
		int port = freePort();

		try (var worker = start(Map.of(), "--server.port=" + port)) {
			assertThat(worker).isNotInstanceOf(WebApplicationContext.class);
			assertThatThrownBy(() -> new Socket(InetAddress.getLoopbackAddress(), port).close())
				.isInstanceOf(ConnectException.class);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "jakarta.servlet.Servlet", "org.apache.catalina.startup.Tomcat",
			"org.springframework.boot.web.server.WebServer" })
	void applicationHasNoClassOfAWebServer(String className) {
		assertThat(ClassUtils.isPresent(className, getClass().getClassLoader())).isFalse();
	}

	/// Java ends the process when only daemon threads are left, and virtual threads are daemon threads.
	@Test
	void workerStaysOnWhenNoBrokerAnswers(CapturedOutput output) {
		Set<Thread> ofTheTest = threadsThatKeepTheProcess();

		try (var _ = start(Map.of())) {
			await("the cause in the log").atMost(LONGEST_WAIT).until(() -> output.getAll().contains("not-reachable"));

			assertThat(threadsThatKeepTheProcess()).as("the threads that keep the process").anyMatch(
					thread -> !ofTheTest.contains(thread));
		}
	}

	private ConfigurableApplicationContext start(Map<String, String> environmentVariables, String... moreArgs) {
		List<String> args = new ArrayList<>(List.of("--" + WithoutABroker.HOST, "--" + WithoutABroker.PORT));
		args.addAll(List.of(moreArgs));
		return WorkerStartup.run(environmentVariables, dataDir(), args.toArray(String[]::new));
	}

	private Path dataDir() {
		return tmp.resolve("data");
	}

	private Path configuration(String yml, String envFile) throws IOException {
		Path directory = Files.createDirectory(tmp.resolve("config"));
		Files.writeString(directory.resolve("application.yml"), yml);
		Files.writeString(directory.resolve("opencelium.env"), envFile);
		return directory;
	}

	private static String locationOf(Path configuration) {
		return "--spring.config.additional-location=file:" + configuration + "/";
	}

	private static void assertStopsAndNames(String property, CapturedOutput output, ThrowingCallable start) {
		Throwable failure = catchThrowable(start);

		assertThat(Stream.iterate(failure, cause -> cause != null, Throwable::getCause))
			.as("the failure of the start and its causes: %s", failure)
			.anySatisfy(cause -> assertThat(cause).isInstanceOfSatisfying(BootstrapPropertyException.class,
					refused -> assertThat(refused.propertyName()).isEqualTo(property)));
		assertThat(output).contains("APPLICATION FAILED TO START").contains("Property: " + property);
	}

	private static List<String> warningsOf(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("WARN")).toList();
	}

	/// A warning can name a property in the form of Spring or in the form of an environment variable.
	private static String namesIn(List<String> warnings) {
		return String.join("\n", warnings).toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
	}

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	private static Set<Thread> threadsThatKeepTheProcess() {
		return Thread.getAllStackTraces().keySet().stream().filter(thread -> !thread.isDaemon()).collect(Collectors.toSet());
	}

}
