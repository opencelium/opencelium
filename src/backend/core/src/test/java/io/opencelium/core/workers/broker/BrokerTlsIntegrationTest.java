package io.opencelium.core.workers.broker;

import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Map;

import javax.net.ssl.SSLContext;

import com.unboundid.util.ssl.KeyStoreKeyManager;
import com.unboundid.util.ssl.SSLUtil;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.testsupport.fixture.TestCa;
import io.opencelium.execution.testsupport.fixture.TestCa.ServerCertificate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// Core uses TLS until an admin sets it off, and the worker list gives the cause when core refuses the certificate. The CA
/// certificate of the company repairs the connection without a restart.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BrokerTlsIntegrationTest {

	/// Core reads the settings every 5 seconds. The rest is for a busy computer.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(30);

	private static final String HOST = "localhost";

	private static final String CA_CERTIFICATE = "broker.ca-certificate";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static TestCa ca;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, BrokerTlsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHostAndTheCa(@TempDir Path directory) {
		broker = new LocalRabbitMq(BrokerTlsIntegrationTest.class);
		user = broker.newUser();
		ca = new TestCa(directory);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@BeforeEach
	void startWithoutABroker() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		// Else the list can still give the state that the test before this one left.
		awaitTheBroker(Map.of(WorkerRequests.STATE, "not-set"));
	}

	@Test
	void listGivesConnectedOnlyWhileTheSettingsHaveTheCaCertificateOfTheBroker() {
		try (BrokerRelay relay = relayWith(ca.certificateFor(HOST))) {
			setTheBroker("\"host\": \"" + HOST + "\", \"port\": " + relay.port());
			awaitTheBroker(Map.of(WorkerRequests.STATE, "certificate-refused"));

			SettingsRequests.set(mvc, CA_CERTIFICATE, jsonOf(ca.certificate()));
			awaitTheBroker(Map.of(WorkerRequests.STATE, "connected"));
			assertThat(relay.openConnections()).as("the open connections with TLS").isOne();

			SettingsRequests.set(mvc, CA_CERTIFICATE, "null");
			awaitTheBroker(Map.of(WorkerRequests.STATE, "certificate-refused"));
		}
	}

	/// The first connection shows that core trusts the CA, so only the host name can be the cause of the refusal.
	@Test
	void listGivesCertificateRefusedWhenTheCertificateIsForAnotherHostName() {
		SettingsRequests.set(mvc, CA_CERTIFICATE, jsonOf(ca.certificate()));
		try (BrokerRelay sameName = relayWith(ca.certificateFor(HOST));
				BrokerRelay otherName = relayWith(ca.certificateFor("rabbit.internal"))) {
			setTheBroker("\"host\": \"" + HOST + "\", \"port\": " + sameName.port());
			awaitTheBroker(Map.of(WorkerRequests.STATE, "connected"));

			setTheBroker("\"port\": " + otherName.port());

			awaitTheBroker(Map.of(WorkerRequests.STATE, "certificate-refused"));
		}
	}

	@Test
	void listAndLogHaveTheWarningOnlyAfterAnAdminSetsTlsOff(CapturedOutput output) {
		SettingsRequests.set(mvc, CA_CERTIFICATE, jsonOf(ca.certificate()));
		try (BrokerRelay withTls = relayWith(ca.certificateFor(HOST));
				BrokerRelay withoutTls = new BrokerRelay(broker.host(), broker.port())) {
			setTheBroker("\"host\": \"" + HOST + "\", \"port\": " + withTls.port());
			awaitTheBroker(Map.of(WorkerRequests.STATE, "connected"));
			assertThat(output.getAll().lines()).as("the log with TLS").noneMatch(BrokerTlsIntegrationTest::isATlsWarning);

			setTheBroker("\"port\": " + withoutTls.port() + ", \"tls\": false");

			awaitTheBroker(Map.of(WorkerRequests.STATE, "connected", WorkerRequests.WARNING, "without-tls"));
			assertThat(withoutTls.openConnections()).as("the open connections without TLS").isOne();
			assertThat(output.getAll().lines()).as("the log without TLS").anyMatch(BrokerTlsIntegrationTest::isATlsWarning);
		}
	}

	/// Without a relay, because a relay listens at a free port and not at 5672.
	@Test
	void listGivesConnectedWhenTlsIsOffAndTheSettingsHaveNoPort() {
		assertThat(broker.port())
			.as("the port in %s: this test needs the RabbitMQ of the tests at the default port without TLS",
					LocalRabbitMq.SERVER_VARIABLE)
			.isEqualTo(5672);

		setTheBroker("\"host\": \"" + broker.host() + "\", \"tls\": false");

		awaitTheBroker(Map.of(WorkerRequests.STATE, "connected", WorkerRequests.WARNING, "without-tls"));
	}

	private static BrokerRelay relayWith(ServerCertificate shown) {
		try {
			SSLContext tls = new SSLUtil(
					new KeyStoreKeyManager(shown.keyStore().toFile(), shown.password().toCharArray()), null)
				.createSSLContext();
			return new BrokerRelay(broker.host(), broker.port(), tls);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("The relay has no certificate.", ex);
		}
	}

	private void setTheBroker(String address) {
		MvcTestResult change = SettingsRequests.change(mvc, admin, """
				{"broker": {%s, "virtual-host": "%s", "username": "%s", "password": "%s"}}"""
			.formatted(address, broker.virtualHost(), user.name(), user.password()));
		assertThat(change).as("the change of the broker").hasStatusOk();
	}

	private static boolean isATlsWarning(String line) {
		return line.contains("WARN") && line.contains("TLS");
	}

	private static String jsonOf(String text) {
		return JsonMapper.builder().build().writeValueAsString(text);
	}

	private void awaitTheBroker(Map<String, Object> expected) {
		await("the broker connection in the worker list").atMost(LONGEST_WAIT)
			.until(() -> WorkerRequests.brokerOf(WorkerRequests.list(mvc, admin)), expected::equals);
	}

}
