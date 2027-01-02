package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fixture.KeyTexts;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static io.opencelium.core.testsupport.BrokerOfCore.LONGEST_WAIT;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A person with the broker login reads each heartbeat and sends false ones. Only the worker with the private key changes its
/// entry, and only with a new heartbeat.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class FalseHeartbeatIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final long NUMBER = 1_798_884_000_000L;

	private static final String NAME = "worker-1";

	private static final String FALSE_NAME = "false name";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, FalseHeartbeatIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@TempDir
	Path tmp;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private LogLevel configuredLevel;

	private TestWorker worker;

	private TestWorker otherSender;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(FalseHeartbeatIntegrationTest.class);
		user = broker.newUser();
		connectionOfTheWorkers = TestWorker.connectionTo(broker, user);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		connectionOfTheWorkers.close();
		broker.close();
	}

	@BeforeEach
	void startWithAnEmptyList() {
		configuredLevel = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME).getConfiguredLevel();
		CLOCK.set(NOW);
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		mongo.getCollection("workers").deleteMany(new Document());
		worker = TestWorker.in(tmp.resolve("worker"), NAME, "1.2.0");
		otherSender = TestWorker.in(tmp.resolve("other"), "worker-2", "1.2.0");
		BrokerOfCore.connectWithAQueue(mvc, admin, broker, user);
	}

	@AfterEach
	void setTheLogLevelBack() {
		// The log level belongs to the JVM, so it must not stay for the next test class.
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, configuredLevel);
	}

	/// The parameters are the worker and the sender with other keys.
	private interface FalseHeartbeat extends BiFunction<TestWorker, TestWorker, byte[]> {

	}

	static Stream<Named<FalseHeartbeat>> falseHeartbeats() {
		return Stream.of(
				Named.of("the public keys of the worker with a proof of another private key",
						(worker, other) -> HeartbeatMessage.write(
								new Heartbeat(FALSE_NAME, "1.2.0", worker.keys().publicKeys(), NUMBER + 9, null),
								other.keys()::sign)),
				Named.of("the last heartbeat again", (worker, _) -> worker.heartbeat(NUMBER)),
				Named.of("an older heartbeat of the worker",
						(worker, _) -> renamed(worker, FALSE_NAME).heartbeat(NUMBER - 1)),
				Named.of("a copy with another name",
						(worker, _) -> replaced(worker.heartbeat(NUMBER + 9), NAME, FALSE_NAME)),
				Named.of("a copy of the last heartbeat with a higher number",
						(worker, _) -> replaced(worker.heartbeat(NUMBER), "" + NUMBER, "" + (NUMBER + 9))),
				Named.of("an incorrect name of the worker itself",
						(worker, _) -> renamed(worker, "false\nname").heartbeat(NUMBER + 9)),
				Named.of("a heartbeat of the worker above 8 KB",
						(worker, _) -> with8KbOfSpaces(renamed(worker, FALSE_NAME).heartbeat(NUMBER + 9))),
				Named.of("a text", (_, _) -> "a text".getBytes(UTF_8)));
	}

	/// RabbitMQ gives the messages to core in their order, so the heartbeat of the other worker comes after the false one.
	@ParameterizedTest(name = "{0}")
	@MethodSource("falseHeartbeats")
	void listKeepsTheEntryAndTakesTheNextHeartbeatOfTheWorkerWhenAFalseOneCame(FalseHeartbeat falseHeartbeat) {
		Map<String, Object> entry = sendAndAwait(worker, NUMBER);
		CLOCK.advance(Duration.ofMinutes(1));

		connectionOfTheWorkers.sendHeartbeat(falseHeartbeat.apply(worker, otherSender));

		Map<String, Object> ofTheOtherWorker = sendAndAwait(otherSender, 1);
		assertThat(workers()).as("the list after the false heartbeat").containsExactlyInAnyOrder(entry, ofTheOtherWorker);

		CLOCK.advance(Duration.ofMinutes(1));
		assertThat(sendAndAwait(worker, NUMBER + 1)).as("the entry after the next heartbeat of the worker")
			.containsEntry(WorkerRequests.NAME, NAME);
	}

	@Test
	void logAndListHaveNoPrivateKeyAndNoBrokerPasswordWhenTheLevelIsDebug(CapturedOutput output) {
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.DEBUG);

		sendAndAwait(worker, NUMBER);
		connectionOfTheWorkers.sendHeartbeat(
				HeartbeatMessage.write(new Heartbeat(FALSE_NAME, "1.2.0", worker.keys().publicKeys(), NUMBER + 9, null),
						otherSender.keys()::sign));
		sendAndAwait(otherSender, 1);

		String list = LoginRequests.bodyOf(WorkerRequests.list(mvc, admin));
		List<String> privateKeys = Stream.of(worker, otherSender).flatMap(each -> each.privateKeys().stream()).toList();
		assertThat(privateKeys).as("the private keys in the 2 files").hasSizeGreaterThanOrEqualTo(4);
		assertThat(privateKeys).as("the private keys in the log")
			.noneMatch(key -> KeyTexts.hasAPartOf(key, output.getAll()));
		assertThat(privateKeys).as("the private keys in the list").noneMatch(key -> KeyTexts.hasAPartOf(key, list));
		assertThat(output.getAll()).contains("DEBUG").doesNotContain(user.password());
		assertThat(list).doesNotContain(user.password());
	}

	private Map<String, Object> sendAndAwait(TestWorker sender, long number) {
		connectionOfTheWorkers.sendHeartbeat(sender.heartbeat(number));
		return await("the heartbeat in the list").atMost(LONGEST_WAIT)
			.until(() -> workers().stream()
				.filter(entry -> sender.id().equals(entry.get(WorkerRequests.ID))
						&& CLOCK.instant().toString().equals(entry.get(WorkerRequests.LAST_HEARTBEAT_AT)))
				.toList(), found -> found.size() == 1)
			.getFirst();
	}

	private List<Map<String, Object>> workers() {
		return WorkerRequests.workersOf(WorkerRequests.list(mvc, admin));
	}

	private static TestWorker renamed(TestWorker worker, String name) {
		return new TestWorker(worker.dataDirectory(), worker.keys(), name, worker.version());
	}

	private static byte[] replaced(byte[] message, String text, String other) {
		String json = new String(message, UTF_8);
		assertThat(json).contains(text);
		return json.replace(text, other).getBytes(UTF_8);
	}

	private static byte[] with8KbOfSpaces(byte[] message) {
		byte[] larger = Arrays.copyOf(message, message.length + 8 * 1024);
		Arrays.fill(larger, message.length, larger.length, (byte) ' ');
		return larger;
	}

}
