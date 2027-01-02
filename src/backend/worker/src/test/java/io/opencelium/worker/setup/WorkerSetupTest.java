package io.opencelium.worker.setup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fixture.ReceivedHeartbeat;
import io.opencelium.worker.testsupport.WorkerSetupRun;
import io.opencelium.worker.testsupport.WorkerStartup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// From the typed answers to the written files, the started worker and its heartbeat on RabbitMQ.
@ExtendWith(OutputCaptureExtension.class)
class WorkerSetupTest {

	private static final String EXCHANGE = "opencelium.heartbeats";

	/// A worker sends each 10 seconds. The rest is for a busy computer.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(40);

	private static final Duration TIME_BETWEEN_2_LOOKS = Duration.ofMillis(250);

	private static LocalRabbitMq broker;

	@TempDir
	Path tmp;

	private final String name = "Worker \"1\" #2: ${x} \\ " + UUID.randomUUID();

	/// Each written form of the broker password has this part without a change, so a search for it finds them all.
	private final String partOfThePassword = "Pw-" + UUID.randomUUID();

	/// The shell, YAML and the placeholders of Spring give a meaning to the other characters.
	private final String password = " " + partOfThePassword + " \"' \\ #$HOME `a` &|;: ${x} \\${y} %40 ${z";

	private WorkerSetupRun setup;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerSetupTest.class);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@BeforeEach
	void aTerminal() {
		setup = new WorkerSetupRun(tmp);
	}

	@Test
	void workerSendsAHeartbeatWithTheTypedNameWhenTheWrittenFilesStartIt() {
		Path dataDir = tmp.resolve("data #1 ${x}");
		setup.type(answers(dataDir, broker.newUser(password)));
		var worker = new AtomicReference<ConfigurableApplicationContext>();

		OptionalInt exitCode = setup.launch(arguments -> worker.set(start(arguments)));

		try (var _ = worker.get()) {
			assertThat(exitCode).isEmpty();
			assertThat(awaitAHeartbeat().heartbeat().name()).isEqualTo(name);
			assertThat(dataDir.resolve("worker.keys")).as("the key file in the typed data directory").exists();
		}
	}

	@Test
	void onlyTheEnvFileAndItsOldCopyHoldTheBrokerPasswordWhenTheLevelIsDebug(CapturedOutput output) throws IOException {
		BrokerUser user = broker.newUser(password);
		setup.type(answers(tmp.resolve("data"), user)).launch();
		setup.type(answers(tmp.resolve("data"), user));

		setup.launch(arguments -> {
			try (var _ = start(arguments)) {
				await("the connection to RabbitMQ").atMost(LONGEST_WAIT)
					.until(() -> output.getAll().contains("The state of the broker connection is connected."));
			}
		}, "setup", "--logging.level.root=DEBUG");

		assertThat(filesWith(partOfThePassword)).containsExactlyInAnyOrder(setup.envFile(),
				setup.envFile().resolveSibling("opencelium.env.bak"));
		assertThat(setup.startArguments()).hasValueSatisfying(
				arguments -> assertThat(arguments).noneMatch(argument -> argument.contains(partOfThePassword)));
		assertThat(setup.screen() + setup.standardOutput() + setup.standardError()).contains("***")
			.doesNotContain(partOfThePassword);
		assertThat(output.getAll()).contains("DEBUG").doesNotContain(partOfThePassword);
	}

	@Test
	void envFileAndItsOldCopyAreReadableOnlyByTheirOwnerWhenTheOldFileWasReadableByEveryone() throws IOException {
		assumeTrue(Files.getFileStore(tmp).supportsFileAttributeView("posix"), "the files have permissions");
		Files.createDirectory(setup.configDirectory());
		Files.writeString(setup.envFile(), "OC_BROKER_PASSWORD=" + partOfThePassword + "\n");
		Files.setPosixFilePermissions(setup.envFile(), PosixFilePermissions.fromString("rw-r--r--"));
		setup.type(answers(tmp.resolve("data"), new BrokerUser("oc-worker", password)));

		OptionalInt exitCode = setup.launch("setup");

		Path oldCopy = setup.envFile().resolveSibling("opencelium.env.bak");
		assertThat(exitCode).isEmpty();
		assertThat(permissionsOf(setup.envFile())).isEqualTo("rw-------");
		assertThat(permissionsOf(oldCopy)).isEqualTo("rw-------");
		assertThat(oldCopy).content().isEqualTo("OC_BROKER_PASSWORD=" + partOfThePassword + "\n");
	}

	@Test
	void setupNamesTheWorkerForTheWorkerListBeforeTheWorkerStarts() {
		setup.type(answers(tmp.resolve("data"), new BrokerUser("oc-worker", password)));
		var screenAtTheStart = new AtomicReference<String>();

		setup.launch(_ -> screenAtTheStart.set(setup.screen()));

		// The summary before has the worker name too. A line break of the screen can be between 2 words.
		assertThat(screenAtTheStart.get()).isNotNull();
		String afterTheSummary = screenAtTheStart.get()
			.substring(screenAtTheStart.get().indexOf("Write the files?"))
			.replaceAll("\\s+", " ");
		assertThat(afterTheSummary).contains(name, "admin", "worker list");
	}

	static Stream<Arguments> answersWithACancel() {
		return Stream.of(Arguments.of("the worker name", List.of("q")),
				Arguments.of("the data directory", List.of("worker-1", "q")),
				Arguments.of("the host", List.of("worker-1", "<data>", "q")),
				Arguments.of("TLS", List.of("worker-1", "<data>", "localhost", "q")),
				Arguments.of("the CA certificate file", List.of("worker-1", "<data>", "localhost", "y", "q")),
				Arguments.of("the port", List.of("worker-1", "<data>", "localhost", "n", "q")),
				Arguments.of("the virtual host", List.of("worker-1", "<data>", "localhost", "n", "5672", "q")),
				Arguments.of("the broker username", List.of("worker-1", "<data>", "localhost", "n", "5672", "/", "q")),
				// The input ends here, because q is text of the broker password.
				Arguments.of("the broker password",
						List.of("worker-1", "<data>", "localhost", "n", "5672", "/", "oc-worker")),
				Arguments.of("the summary, with q",
						List.of("worker-1", "<data>", "localhost", "n", "5672", "/", "oc-worker", "<password>", "q")),
				Arguments.of("the summary, with no",
						List.of("worker-1", "<data>", "localhost", "n", "5672", "/", "oc-worker", "<password>", "n")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("answersWithACancel")
	void setupWritesNoFileAndStartsNoWorkerWhenTheUserCancels(String question, List<String> answers) throws IOException {
		setup.type(answers.stream()
			.map(answer -> answer.replace("<data>", tmp.resolve("data").toString()).replace("<password>", password))
			.toList());

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).hasValue(0);
		assertThat(setup.screen()).endsWith("Setup cancelled. Nothing was written.\n");
		assertThat(tmp).isEmptyDirectory();
		assertThat(setup.startArguments()).as("a start of the worker").isEmpty();
	}

	/// Without TLS, because the RabbitMQ of the tests has no certificate.
	private List<String> answers(Path dataDir, BrokerUser user) {
		return List.of(name, dataDir.toString(), broker.host(), "n", String.valueOf(broker.port()), broker.virtualHost(),
				user.name(), user.password(), "y");
	}

	private ConfigurableApplicationContext start(String[] arguments) {
		return WorkerStartup.runWithTheFilesIn(setup.configDirectory(), arguments);
	}

	private static ReceivedHeartbeat awaitAHeartbeat() {
		await("the exchange of the heartbeats").atMost(LONGEST_WAIT)
			.pollInterval(TIME_BETWEEN_2_LOOKS)
			.until(() -> broker.hasExchange(EXCHANGE));
		String queue = broker.newQueueOn(EXCHANGE);
		List<byte[]> messages = new ArrayList<>();
		await("a heartbeat").atMost(LONGEST_WAIT)
			.pollInterval(TIME_BETWEEN_2_LOOKS)
			.until(() -> messages.addAll(broker.takeMessages(queue)));
		return ReceivedHeartbeat.of(messages.getFirst());
	}

	/// A file of the worker can have bytes that are no text.
	private List<Path> filesWith(String text) throws IOException {
		List<Path> found = new ArrayList<>();
		try (Stream<Path> files = Files.walk(tmp)) {
			for (Path file : files.filter(Files::isRegularFile).toList()) {
				if (Files.readString(file, StandardCharsets.ISO_8859_1).contains(text)) {
					found.add(file);
				}
			}
		}
		return found;
	}

	private static String permissionsOf(Path file) throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(file));
	}

}
