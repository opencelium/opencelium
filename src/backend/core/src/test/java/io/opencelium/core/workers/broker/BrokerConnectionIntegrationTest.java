package io.opencelium.core.workers.broker;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// An admin sets the broker connection, and the worker list shows its state. Core finds each change of a setting and each
/// repair by itself, without a restart. Each case has its own relay, so no state of an earlier case looks like its own.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BrokerConnectionIntegrationTest {

	/// Core reads the settings every 5 seconds. The rest is for a busy computer.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(30);

	private static final String CONNECTED = "connected";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, BrokerConnectionIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private LogLevel configuredLevel;

	private BrokerRelay relay;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(BrokerConnectionIntegrationTest.class);
		user = broker.newUser();
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@BeforeEach
	void startWithoutABroker() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		configuredLevel = logging.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME).getConfiguredLevel();
		relay = new BrokerRelay(broker.host(), broker.port());
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	@AfterEach
	void closeTheRelay() {
		// The log level belongs to the JVM, so it must not stay for the next test class.
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, configuredLevel);
		relay.close();
	}

	@Test
	void listGivesConnectedWithTheWarningOnlyWhileTheSettingsHaveABroker(CapturedOutput output) {
		awaitTheState("not-set");

		setTheBroker(relay, user.password());
		awaitTheState(CONNECTED);

		assertThat(brokerInTheList()).containsEntry(WorkerRequests.WARNING, "without-tls");
		assertThat(output.getAll().lines()).as("the lines of the application log")
			.anyMatch(line -> line.contains("WARN") && line.contains("TLS"));

		SettingsRequests.set(mvc, "broker.host", "null");
		awaitTheState("not-set");

		await("the end of the connection").atMost(LONGEST_WAIT).until(() -> relay.openConnections() == 0);
	}

	@Test
	void listGivesLoginRefusedWhileThePasswordOrTheVirtualHostIsIncorrectAndNoLogLineHasAPassword(CapturedOutput output) {
		logging.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.DEBUG);
		String incorrect = "Pw-" + UUID.randomUUID();

		setTheBroker(relay, user.password());
		awaitTheState(CONNECTED);

		SettingsRequests.set(mvc, "broker.password", "\"" + incorrect + "\"");
		awaitTheState("login-refused");
		SettingsRequests.set(mvc, "broker.password", "\"" + user.password() + "\"");
		awaitTheState(CONNECTED);

		SettingsRequests.set(mvc, "broker.virtual-host", "\"" + broker.virtualHost() + "_2\"");
		awaitTheState("login-refused");

		assertThat(output.getAll()).contains("DEBUG").doesNotContain(incorrect).doesNotContain(user.password());
		assertThat(LoginRequests.bodyOf(WorkerRequests.list(mvc, admin))).doesNotContain(user.password());
	}

	/// The cut of the new address shows that the state is the one of the new connection, and not the old `connected`.
	@Test
	void listGivesTheStateOfTheNewAddressAndNotReachableUntilItsBrokerIsBack() {
		setTheBroker(relay, user.password());
		awaitTheState(CONNECTED);

		try (BrokerRelay newAddress = new BrokerRelay(broker.host(), broker.port())) {
			setTheBroker(newAddress, user.password());
			await("the connection to the new address only").atMost(LONGEST_WAIT)
				.until(() -> newAddress.openConnections() == 1 && relay.openConnections() == 0);
			awaitTheState(CONNECTED);

			newAddress.cut();
			awaitTheState("not-reachable");

			newAddress.restore();
			awaitTheState(CONNECTED);
			assertThat(newAddress.openConnections()).as("the open connections to the new address").isOne();
			assertThat(relay.openConnections()).as("the open connections to the old address").isZero();
		}
	}

	private void setTheBroker(BrokerRelay address, String password) {
		MvcTestResult change = SettingsRequests.change(mvc, admin, """
				{"broker": {"host": "%s", "port": %d, "tls": false, "virtual-host": "%s", "username": "%s", "password": "%s"}}"""
			.formatted(address.host(), address.port(), broker.virtualHost(), user.name(), password));
		assertThat(change).as("the change of the broker").hasStatusOk();
	}

	private void awaitTheState(String state) {
		await("the state of the broker connection").atMost(LONGEST_WAIT)
			.until(() -> brokerInTheList().get(WorkerRequests.STATE), state::equals);
	}

	private Map<String, Object> brokerInTheList() {
		return WorkerRequests.brokerOf(WorkerRequests.list(mvc, admin));
	}

}
