package io.opencelium.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

import io.opencelium.common.transport.WorkerPublicKeys;
import io.opencelium.execution.secrets.WorkerKeyFile;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.testsupport.fixture.KeyTexts;
import io.opencelium.execution.testsupport.fixture.ReceivedHeartbeat;
import io.opencelium.execution.testsupport.fixture.TestCoreKey;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.worker.testsupport.WithoutABroker;
import io.opencelium.worker.testsupport.WorkerStartup;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

@ExtendWith(OutputCaptureExtension.class)
class WorkerHeartbeatTest {

	private static final String EXCHANGE = "opencelium.heartbeats";

	/// A worker tries to connect each 5 seconds and sends each 10 seconds. The rest is for a busy computer.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(40);

	private static final Duration TIME_BETWEEN_2_LOOKS = Duration.ofMillis(250);

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	/// The queue stays for the next tests, because only a worker makes the exchange.
	private static @Nullable String queue;

	@TempDir
	Path tmp;

	/// The queue also has the heartbeats of the workers of the other tests.
	private final String name = "worker-" + UUID.randomUUID();

	private final List<byte[]> messages = new ArrayList<>();

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerHeartbeatTest.class);
		user = broker.newUser();
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		queue = null;
		broker.close();
	}

	@Test
	void workerSendsASignedHeartbeatAndLogsItsWorkerIdWhenItStarts(CapturedOutput output) {
		try (var _ = worker(broker.host(), broker.port())) {
			ReceivedHeartbeat received = awaitTheNextHeartbeat();

			WorkerPublicKeys keys = received.heartbeat().publicKeys();
			assertThat(received.heartbeat().name()).isEqualTo(name);
			assertThat(received.heartbeat().version()).isNotBlank();
			assertThat(hasACorrectSignature(received)).as("the signature, with the public key of the heartbeat").isTrue();
			assertThat(output).contains(keys.workerId());
		}
	}

	@Test
	void workerSendsTheSamePublicKeysAndAHigherNumberWhenItStartsAgain() {
		ReceivedHeartbeat first;
		try (var _ = worker(broker.host(), broker.port())) {
			first = awaitTheNextHeartbeat();
		}
		takeTheHeartbeats();
		long last = heartbeatOf(messages.getLast()).heartbeat().number();

		try (var _ = worker(broker.host(), broker.port())) {
			ReceivedHeartbeat second = awaitTheNextHeartbeat();

			assertThat(second.heartbeat().publicKeys().encryptionKey())
				.isEqualTo(first.heartbeat().publicKeys().encryptionKey());
			assertThat(second.heartbeat().publicKeys().signatureKey())
				.isEqualTo(first.heartbeat().publicKeys().signatureKey());
			assertThat(second.heartbeat().number()).isGreaterThan(last);
			assertThat(hasACorrectSignature(second)).as("the signature after the second start").isTrue();
		}
	}

	@Test
	void workerNamesItsFirstCoreAndWarnsAboutThePublicKeyOfAnotherCoreAlsoWhenItStartsAgain(CapturedOutput output) {
		String workerId;
		try (var _ = worker(broker.host(), broker.port())) {
			ReceivedHeartbeat first = awaitTheNextHeartbeat();
			assertThat(first.heartbeat().coreId()).as("the core ID of a new worker").isNull();
			workerId = first.heartbeat().publicKeys().workerId();

			sendToTheWorker(workerId, TestCoreKey.FIRST);
			awaitAHeartbeatOf(TestCoreKey.FIRST);
			assertThat(queuesOf(workerId)).as("the queue of the running worker").hasSize(1);
		}
		takeTheHeartbeats();
		await("the end of the queue of the stopped worker").atMost(LONGEST_WAIT)
			.pollInterval(TIME_BETWEEN_2_LOOKS)
			.until(() -> queuesOf(workerId).isEmpty());

		try (var _ = worker(broker.host(), broker.port())) {
			assertThat(awaitTheNextHeartbeat().heartbeat().coreId()).as("the core ID after the second start")
				.isEqualTo(TestCoreKey.FIRST.id());
			assertThat(warningsAboutAPublicKey(output)).as("the warnings before the public key of another core").isEmpty();

			sendToTheWorker(workerId, TestCoreKey.OTHER);
			await("the warning about the public key of another core").atMost(LONGEST_WAIT)
				.until(() -> !warningsAboutAPublicKey(output).isEmpty());
			takeTheHeartbeats();

			assertThat(awaitTheNextHeartbeat().heartbeat().coreId()).as("the core ID after the public key of another core")
				.isEqualTo(TestCoreKey.FIRST.id());
		}
	}

	@Test
	void workerSendsItsHeartbeatAfterEachNewConnectionWhenTheBrokerWasAway(CapturedOutput output) {
		try (BrokerRelay relay = new BrokerRelay(broker.host(), broker.port())) {
			relay.cut();
			try (var _ = worker(relay.host(), relay.port())) {
				awaitNotReachable(1, output);

				relay.restore();
				awaitTheNextHeartbeat();

				relay.cut();
				awaitNotReachable(2, output);
				takeTheHeartbeats();
				long last = heartbeatOf(messages.getLast()).heartbeat().number();

				relay.restore();
				assertThat(awaitTheNextHeartbeat().heartbeat().number()).isGreaterThan(last);
			}
		}
	}

	@Test
	void logAndHeartbeatHaveNoPrivateKeyAndNoPasswordWhenTheLevelIsDebug(CapturedOutput output) {
		try (var _ = worker(broker.host(), broker.port(), "--logging.level.root=DEBUG")) {
			awaitTheNextHeartbeat();
		}

		List<String> texts = messages.stream().map(message -> new String(message, UTF_8)).toList();
		List<String> privateKeys = KeyTexts.ofThePrivateKeysIn(keyFile(),
				heartbeatOf(messages.getFirst()).heartbeat().publicKeys());
		assertThat(privateKeys).as("the private keys in the file").hasSizeGreaterThanOrEqualTo(2);
		assertThat(output.getAll()).contains("DEBUG").doesNotContain(user.password());
		assertThat(texts).as("the heartbeats").noneMatch(text -> text.contains(user.password()));
		assertThat(privateKeys).as("the private keys in the log")
			.noneMatch(key -> KeyTexts.hasAPartOf(key, output.getAll()));
		assertThat(privateKeys).as("the private keys in a heartbeat")
			.noneMatch(key -> texts.stream().anyMatch(text -> KeyTexts.hasAPartOf(key, text)));
	}

	@Test
	void startStopsAndNamesTheFileWithoutAKeyTextWhenTheKeyFileIsDamaged(CapturedOutput output) throws IOException {
		new WorkerKeyFile(Files.createDirectory(dataDir())).loadOrCreate();
		List<String> keys = KeyTexts.in(keyFile());
		String content = Files.readString(keyFile());
		String damaged = content.substring(0, content.length() / 2);
		Files.writeString(keyFile(), damaged);

		Throwable failure = catchThrowable(() -> WorkerStartup
			.run(Map.of(), dataDir(), "--" + WithoutABroker.HOST, "--" + WithoutABroker.PORT, "--logging.level.root=DEBUG")
			.close());

		assertThat(Stream.iterate(failure, Objects::nonNull, Throwable::getCause))
			.as("the failure of the start and its causes: %s", failure)
			.hasAtLeastOneElementOfType(BootstrapPropertyException.class);
		assertThat(output).contains("APPLICATION FAILED TO START").contains(keyFile().toString());
		assertThat(keys).as("the keys in the log").noneMatch(key -> KeyTexts.hasAPartOf(key, output.getAll()));
		assertThat(Files.readString(keyFile())).as("the key file after the start").isEqualTo(damaged);
	}

	private ConfigurableApplicationContext worker(String host, int port, String... moreArgs) {
		List<String> args = new ArrayList<>(List.of("--opencelium.worker.name=" + name, "--spring.rabbitmq.host=" + host,
				"--spring.rabbitmq.port=" + port, "--spring.rabbitmq.virtual-host=" + broker.virtualHost(),
				"--spring.rabbitmq.username=" + user.name(), "--spring.rabbitmq.ssl.enabled=false"));
		args.addAll(List.of(moreArgs));
		return WorkerStartup.run(Map.of("SPRING_RABBITMQ_PASSWORD", user.password()), dataDir(),
				args.toArray(String[]::new));
	}

	private Path dataDir() {
		return tmp.resolve("data");
	}

	private Path keyFile() {
		return dataDir().resolve("worker.keys");
	}

	private ReceivedHeartbeat awaitTheNextHeartbeat() {
		int before = messages.size();
		await("the exchange of the heartbeats").atMost(LONGEST_WAIT)
			.pollInterval(TIME_BETWEEN_2_LOOKS)
			.until(() -> broker.hasExchange(EXCHANGE));
		if (queue == null) {
			queue = broker.newQueueOn(EXCHANGE);
		}
		await("the next heartbeat").atMost(LONGEST_WAIT).pollInterval(TIME_BETWEEN_2_LOOKS).until(() -> {
			takeTheHeartbeats();
			return messages.size() > before;
		});
		return heartbeatOf(messages.get(before));
	}

	private void awaitAHeartbeatOf(TestCoreKey core) {
		await("the heartbeat with the core ID").atMost(LONGEST_WAIT).pollInterval(TIME_BETWEEN_2_LOOKS).until(() -> {
			takeTheHeartbeats();
			return core.id().equals(heartbeatOf(messages.getLast()).heartbeat().coreId());
		});
	}

	/// The worker makes its queue only after its connection, so the first tries can find none.
	private static void sendToTheWorker(String workerId, TestCoreKey core) {
		await("the queue of the worker for the public key of a core").atMost(LONGEST_WAIT)
			.pollInterval(TIME_BETWEEN_2_LOOKS)
			.until(() -> broker.publish("opencelium.workers", workerId, core.message()));
	}

	private static List<String> queuesOf(String workerId) {
		return broker.queues()
			.keySet()
			.stream()
			.filter(queue -> queue.startsWith("opencelium.worker." + workerId + "."))
			.toList();
	}

	private static List<String> warningsAboutAPublicKey(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("WARN") && line.contains("public key")).toList();
	}

	private void takeTheHeartbeats() {
		broker.takeMessages(queue)
			.stream()
			.filter(message -> heartbeatOf(message).heartbeat().name().equals(name))
			.forEach(messages::add);
	}

	private static ReceivedHeartbeat heartbeatOf(byte[] message) {
		return ReceivedHeartbeat.of(message);
	}

	/// The worker writes the state of its connection to the log only after a change.
	private static void awaitNotReachable(int times, CapturedOutput output) {
		await("the state of the connection in the log").atMost(LONGEST_WAIT)
			.until(() -> output.getAll()
				.lines()
				.filter(line -> line.contains("The state of the broker connection is not-reachable"))
				.count() == times);
	}

	private static boolean hasACorrectSignature(ReceivedHeartbeat received) {
		try {
			Signature check = Signature.getInstance("Ed25519");
			check.initVerify(KeyFactory.getInstance("Ed25519")
				.generatePublic(new X509EncodedKeySpec(received.heartbeat().publicKeys().signatureKey())));
			check.update(received.signedBytes());
			return check.verify(received.signature());
		}
		catch (GeneralSecurityException ex) {
			throw new AssertionError("The key or the signature is not one of Ed25519.", ex);
		}
	}

}
