package io.opencelium.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.testsupport.fixture.TestCa;
import io.opencelium.execution.testsupport.fixture.TestCa.ServerCertificate;
import io.opencelium.worker.testsupport.WorkerStartup;
import io.opencelium.worker.testsupport.fixture.ServerTls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A worker has no API, so its application log is the only place that shows the state of its broker connection.
@ExtendWith(OutputCaptureExtension.class)
class WorkerBrokerConnectionTest {

	/// The worker tries again after some seconds. The rest is for a busy computer.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(30);

	private static final Pattern STATE = Pattern
		.compile("(?<![\\w-])(connected|not-reachable|login-refused|certificate-refused)(?![\\w-])");

	private static final String TLS_HOST = "localhost";

	private static final String WITHOUT_TLS = "--spring.rabbitmq.ssl.enabled=false";

	private static final String EACH_LINE = "--logging.level.root=DEBUG";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static TestCa ca;

	private static String trustTheCa;

	@TempDir
	Path tmp;

	@BeforeAll
	static void makeTheVirtualHostAndTheCa(@TempDir Path directory) throws IOException {
		broker = new LocalRabbitMq(WorkerBrokerConnectionTest.class);
		user = broker.newUser();
		ca = new TestCa(directory);
		trustTheCa = "--opencelium.worker.broker-ca-certificate-file="
				+ Files.writeString(directory.resolve("company-ca.pem"), ca.certificate());
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@Test
	void workerLogsEachStateAndConnectsAgainWhenTheBrokerIsBack(CapturedOutput output) {
		try (BrokerRelay relay = new BrokerRelay(broker.host(), broker.port())) {
			relay.cut();
			try (var _ = worker(user, relay.host(), relay.port(), WITHOUT_TLS)) {
				awaitStates(output, "not-reachable");

				relay.restore();
				awaitStates(output, "not-reachable", "connected");

				relay.cut();
				awaitStates(output, "not-reachable", "connected", "not-reachable");

				relay.restore();
				awaitStates(output, "not-reachable", "connected", "not-reachable", "connected");
				assertThat(relay.openConnections()).as("the open connections").isOne();
			}
		}
	}

	static Stream<Arguments> loginsThatTheBrokerRefuses() {
		return Stream.of(
				Arguments.of("an incorrect password", new BrokerUser(user.name(), "Pw-" + UUID.randomUUID())),
				Arguments.of("no permission for the virtual host", broker.newUserWithoutPermission()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("loginsThatTheBrokerRefuses")
	void workerLogsLoginRefusedWithoutThePasswordWhenTheBrokerRefusesTheLogin(String reason, BrokerUser refused,
			CapturedOutput output) {
		try (var _ = worker(refused, broker.host(), broker.port(), WITHOUT_TLS, EACH_LINE)) {
			awaitStates(output, "login-refused");
		}

		assertThat(output.getAll()).as(reason).contains("DEBUG").doesNotContain(refused.password());
	}

	/// The library logs in as `guest` for a value that it does not get, and `guest` has each permission on this virtual host.
	@Test
	void workerLogsLoginRefusedWhenNoUsernameAndNoPasswordIsSet(CapturedOutput output) {
		try (var _ = WorkerStartup.run(Map.of(), dataDir(), "--spring.rabbitmq.host=" + broker.host(),
				"--spring.rabbitmq.port=" + broker.port(), "--spring.rabbitmq.virtual-host=" + broker.virtualHost(),
				WITHOUT_TLS)) {
			awaitStates(output, "login-refused");
		}
	}

	static Stream<Arguments> certificatesThatAreNotTrusted() {
		return Stream.of(Arguments.of("a CA that Java does not know", ca.certificateFor(TLS_HOST), List.of()),
				Arguments.of("another host name", ca.certificateFor("rabbit.internal"), List.of(trustTheCa)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("certificatesThatAreNotTrusted")
	void workerLogsCertificateRefusedWhenTheCertificateIsNotTrusted(String reason, ServerCertificate shown,
			List<String> moreArgs, CapturedOutput output) {
		try (BrokerRelay relay = relayWith(shown);
				var _ = worker(user, TLS_HOST, relay.port(), moreArgs.toArray(String[]::new))) {
			awaitStates(output, "certificate-refused");
		}
	}

	@Test
	void workerConnectsWithoutAWarningWhenItsFileHasTheCaCertificateOfTheBroker(CapturedOutput output) {
		try (BrokerRelay relay = relayWith(ca.certificateFor(TLS_HOST));
				var _ = worker(user, TLS_HOST, relay.port(), trustTheCa)) {
			awaitStates(output, "connected");

			assertThat(relay.openConnections()).as("the open connections with TLS").isOne();
			assertThat(output.getAll().lines()).noneMatch(WorkerBrokerConnectionTest::isATlsWarning);
		}
	}

	@Test
	void workerConnectsWithAWarningAndLogsNoPasswordWhenTlsIsOff(CapturedOutput output) {
		try (var _ = worker(user, broker.host(), broker.port(), WITHOUT_TLS, EACH_LINE)) {
			awaitStates(output, "connected");
		}

		assertThat(output.getAll().lines()).anyMatch(WorkerBrokerConnectionTest::isATlsWarning);
		assertThat(output.getAll()).contains("DEBUG").doesNotContain(user.password());
	}

	@Test
	void workerConnectsWhenOnlyTheEnvFileHasThePassword(CapturedOutput output) throws IOException {
		Files.writeString(tmp.resolve("application.yml"), """
				spring:
				  rabbitmq:
				    host: %s
				    port: %d
				    virtual-host: %s
				    username: %s
				    password: ${OC_BROKER_PASSWORD}
				    ssl:
				      enabled: false
				""".formatted(broker.host(), broker.port(), broker.virtualHost(), user.name()));
		Files.writeString(tmp.resolve("opencelium.env"), "OC_BROKER_PASSWORD=" + user.password() + "\n");

		try (var _ = WorkerStartup.run(Map.of(), dataDir(), "--spring.config.additional-location=file:" + tmp + "/")) {
			awaitStates(output, "connected");
		}
	}

	private ConfigurableApplicationContext worker(BrokerUser login, String host, int port, String... moreArgs) {
		List<String> args = new ArrayList<>(List.of("--spring.rabbitmq.host=" + host, "--spring.rabbitmq.port=" + port,
				"--spring.rabbitmq.virtual-host=" + broker.virtualHost(), "--spring.rabbitmq.username=" + login.name()));
		args.addAll(List.of(moreArgs));
		return WorkerStartup.run(Map.of("SPRING_RABBITMQ_PASSWORD", login.password()), dataDir(),
				args.toArray(String[]::new));
	}

	private Path dataDir() {
		return tmp.resolve("data");
	}

	private static BrokerRelay relayWith(ServerCertificate shown) {
		return new BrokerRelay(broker.host(), broker.port(), ServerTls.of(shown));
	}

	private static void awaitStates(CapturedOutput output, String... states) {
		await("the states of the broker connection in the log").atMost(LONGEST_WAIT)
			.until(() -> statesIn(output), List.of(states)::equals);
	}

	/// 2 equal states are 1 state, because the worker can log each try. Without the level DEBUG, where a library can write one
	/// of the words.
	private static List<String> statesIn(CapturedOutput output) {
		List<String> logged = output.getAll()
			.lines()
			.filter(line -> !line.contains("DEBUG"))
			.flatMap(line -> STATE.matcher(line).results().map(MatchResult::group))
			.toList();
		List<String> states = new ArrayList<>();
		for (String state : logged) {
			if (states.isEmpty() || !states.getLast().equals(state)) {
				states.add(state);
			}
		}
		return states;
	}

	private static boolean isATlsWarning(String line) {
		return line.contains("WARN") && line.contains("TLS");
	}

}
