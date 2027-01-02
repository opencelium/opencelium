package io.opencelium.core.workers.broker;

import java.nio.file.Path;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.execution.testsupport.fixture.TestCa;

import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;

/// The host, the port, the choice of TLS and the CA certificate are the address of the kept broker password. A change of 1 of
/// them must give the password again, so core sends a kept password to no new address. Only a reset of the host does not need
/// it.
@MongoIntegrationTest
@AutoConfigureMockMvc
class BrokerPasswordAddressTest {

	private static final String PASSWORD = "Pw-" + UUID.randomUUID();

	private static final String PASSWORD_FIELD = "\"password\": \"" + PASSWORD + "\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, BrokerPasswordAddressTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private String admin;

	private Document before;

	@BeforeEach
	void keepAPasswordForTheAddress() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(change("\"host\": \"rabbit.internal\", \"port\": 5673, \"username\": \"oc\", " + PASSWORD_FIELD))
			.as("the first address").hasStatusOk();
		before = storedBroker();
	}

	/// Without TLS, the kept password goes to the same RabbitMQ as plaintext.
	@ParameterizedTest
	@ValueSource(strings = { "\"host\": \"attacker.example\"", "\"port\": 5674", "\"port\": null", "\"port\": 5672",
			"\"tls\": false", "\"host\": \"attacker.example\", \"port\": 5674, \"username\": \"oc-2\"" })
	void patchGivesInvalidSettingsAndChangesNothingWhenANewAddressComesWithoutThePassword(String fields) {
		MvcTestResult change = change(fields);

		assertRefused(change);
		assertThat(storedBroker()).as("the stored broker settings").isEqualTo(before);
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the stored secrets").isOne();
	}

	@Test
	void patchChangesTheAddressOnlyWhenItGivesThePasswordAgain() {
		String newAddress = "\"host\": \"rabbit-2.internal\", \"port\": 5674";
		assertRefused(change(newAddress));

		MvcTestResult change = change(newAddress + ", " + PASSWORD_FIELD);

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath("broker.host")).isEqualTo("rabbit-2.internal");
		assertThat(change).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5674);
	}

	@ParameterizedTest
	@ValueSource(strings = { "\"tls\": true", "\"tls\": null" })
	void patchChangesTlsOnlyWhenItGivesThePasswordAgain(String tlsOn) {
		assertThat(change("\"tls\": false, " + PASSWORD_FIELD)).as("the change to no TLS with the password").hasStatusOk();

		assertRefused(change(tlsOn));

		assertThat(change(tlsOn + ", " + PASSWORD_FIELD)).as("the change to TLS with the password").hasStatusOk();
	}

	/// Else a server with a certificate of the new CA gets the kept password, when the name of the host leads to it.
	@Test
	void patchChangesTheCaCertificateOnlyWhenItGivesThePasswordAgain(@TempDir Path directory) {
		String newCa = caCertificateField(new TestCa(directory).certificate());
		assertRefused(change(newCa));
		assertThat(storedBroker()).as("the stored broker settings").isEqualTo(before);

		assertThat(change(newCa + ", " + PASSWORD_FIELD)).as("the change of the CA with the password").hasStatusOk();
		assertThat(change(newCa + ", \"username\": \"oc-2\"")).as("the change with the same CA").hasStatusOk();

		assertRefused(change(caCertificateField(new TestCa(directory).certificate())));
		assertRefused(change("\"ca-certificate\": null"));
		assertThat(change("\"ca-certificate\": null, " + PASSWORD_FIELD)).as("the reset of the CA with the password")
			.hasStatusOk();
	}

	/// Else 2 changes, a reset and a new host, send the kept password to a new address.
	@Test
	void patchNeedsThePasswordForTheFirstHostAfterAResetAndNotForTheReset() {
		assertThat(change("\"host\": null")).as("the reset of the host").hasStatusOk();
		Document afterTheReset = storedBroker();

		assertRefused(change("\"host\": \"attacker.example\""));

		assertThat(storedBroker()).as("the stored broker settings").isEqualTo(afterTheReset);
		assertThat(change("\"host\": \"rabbit-2.internal\", " + PASSWORD_FIELD)).as("the change with the password")
			.hasStatusOk();
	}

	@Test
	void patchNeedsNoPasswordWhenTheAddressStaysTheSame() {
		String sameAddress = "\"host\": \"rabbit.internal\", \"username\": \"oc-2\", \"virtual-host\": \"/oc\"";
		assertThat(change(sameAddress + ", \"port\": 5673, \"tls\": true")).as("the change with the same address").hasStatusOk();

		assertRefused(change(sameAddress + ", \"port\": 5674"));
	}

	private static String caCertificateField(String certificate) {
		return "\"ca-certificate\": " + JsonMapper.builder().build().writeValueAsString(certificate);
	}

	private MvcTestResult change(String fields) {
		return SettingsRequests.change(mvc, admin, "{\"broker\": {" + fields + "}}");
	}

	private static void assertRefused(MvcTestResult change) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.password");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(change).bodyText().doesNotContain(PASSWORD);
	}

	/// With the reference of the password, which is new after each new password.
	private Document storedBroker() {
		return mongo.getCollection("settings").find().first().get("broker", Document.class);
	}

}
