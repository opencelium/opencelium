package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A connector test applies the limits of the connector and gives the status code 200 with the result. When the full
 * response does not come in {@code timeoutSeconds}, also when the status and the headers came in time, the result is
 * {@code down} with the reason {@code timeout}. A response body larger than 10 MB gives {@code down} with
 * {@code too-large}, and a body of 10 MB or less is read. An unknown host name gives {@code down} with
 * {@code no-connection}. A TLS certificate that the trust store refuses gives {@code down} with {@code tls}, and after
 * the owner sets {@code tlsCertificateCheck} to {@code false}, the same test gives {@code ok}. When the status line
 * came, the result has the status code of the response, also with {@code timeout} for a body that did not come in full
 * in {@code timeoutSeconds} and with {@code too-large}; only a test without a response gives no status code. A value
 * that a header cannot have gives {@code down} with {@code incorrect-value}, and core does not send the request.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1} with an HTTP port and an HTTPS port. The TLS
 * certificate of the HTTPS port is the self-signed certificate that WireMock has. The invoker of the tests is
 * {@link InvokerFiles#statusDesk}, and its test operation {@code getStatus} is <code>GET {url}/status</code> with the
 * header <code>X-Api-Key: {apiKey}</code>. The value of {@code url} of each connector gives its accepted address at the
 * make. A slow body comes from the chunked dribble delay of WireMock: the status and the headers come after 1 interval
 * of 100 ms, and the last of the 100 chunks 10 seconds after the request.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestLimitsTest {

	private static final String STATUS_FILE_NAME = "status-desk.xml";

	private static final String STATUS_PATH = "/status";

	private static final String TEST_URL = "{url}" + STATUS_PATH;

	/** The revision number of a connector after its make, as the value of the header {@code If-Match}. */
	private static final String FIRST_ETAG = "\"1\"";

	/** A short {@code timeoutSeconds}, with a margin for the status and the headers on a busy machine. */
	private static final int SHORT_TIMEOUT_SECONDS = 2;

	/** The slow body: 100 chunks of 1 byte, 1 chunk each 100 ms. */
	private static final int SLOW_CHUNKS = 100;

	private static final int SLOW_BODY_MILLIS = 10_000;

	/** A body larger than 10 MB, also when 1 MB is 1,000,000 bytes and when it is 1,048,576 bytes: 11 × 1,048,576. */
	private static final int LARGER_THAN_10_MB = 11 * 1024 * 1024;

	/** A body of 10 MB or less, also when 1 MB is 1,000,000 bytes and when it is 1,048,576 bytes. */
	private static final int AT_MOST_10_MB = 10_000_000;

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestLimitsTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		externalSystem.server().resetAll();
	}

	@Test
	void connectorTestGivesDownWithTimeoutAndTheStatusCodeWhenTheFullResponseDoesNotComeInTimeoutSeconds() {
		Connector connector = aConnectorOfANewOwner(externalSystem.url(),
				body -> body.put("timeoutSeconds", SHORT_TIMEOUT_SECONDS));
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)
			.withBody("a".repeat(SLOW_CHUNKS)).withChunkedDribbleDelay(SLOW_CHUNKS, SLOW_BODY_MILLIS)));

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "timeout")
			.containsEntry("statusCode", 200);
	}

	/** The top-level domain {@code invalid} is reserved, so no DNS server knows a host name in it. */
	@Test
	void connectorTestGivesDownWithNoConnectionWithoutStatusCodeWhenTheHostNameIsUnknown() {
		Connector connector = aConnectorOfANewOwner("http://unknown.invalid");

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "no-connection")
			.containsEntry("statusCode", null);
	}

	/** The protected value {@code apiKey} ends with the character, for example a line break after a copy of a full line. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("charactersThatAHeaderCannotHave")
	void connectorTestGivesDownWithIncorrectValueAndSendsNoRequestWhenAConnectorValueHasACharacterThatAHeaderCannotHave(
			String form, String character, CapturedOutput output) {
		String marker = "Key-" + UUID.randomUUID();
		Connector connector = aConnectorOfANewOwner(externalSystem.url(),
				body -> ((ObjectNode) body.get("values")).put("apiKey", marker + character));
		answerWithABodyOf(0);

		MvcTestResult test = test(connector);
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "incorrect-value")
			.containsEntry("statusCode", null)
			.containsEntry("step", null)
			.containsEntry("message", "The request \"Get the status\" was not sent, because a value has a character that a"
					+ " header cannot have, or is above a limit. Examine the values of url and apiKey.");
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
		assertThat(LoginRequests.bodyOf(test)).as("the body of the test").doesNotContain(marker);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** Each argument: a description, and the end of the value. */
	static Stream<Arguments> charactersThatAHeaderCannotHave() {
		return Stream.of(arguments("a line break", "\n"), arguments("a character outside ISO-8859-1", "\u20AC"));
	}

	@Test
	void connectorTestGivesDownWithTooLargeAndTheStatusCodeWhenTheResponseBodyIsLargerThan10Mb() {
		Connector connector = aConnectorOfANewOwner(externalSystem.url());
		answerWithABodyOf(LARGER_THAN_10_MB);

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "too-large")
			.containsEntry("statusCode", 200);
	}

	@Test
	void connectorTestGivesOkWhenTheResponseBodyHas10MbOrLess() {
		Connector connector = aConnectorOfANewOwner(externalSystem.url());
		answerWithABodyOf(AT_MOST_10_MB);

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
	}

	@Test
	void connectorTestGivesDownWithTlsWithoutStatusCodeWhenTheTrustStoreRefusesTheCertificate() {
		Connector connector = aConnectorOfANewOwner(externalSystem.httpsUrl());
		answerWithABodyOf(0);

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "tls")
			.containsEntry("statusCode", null);
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
	}

	/**
	 * The first test of the connector checks the TLS certificate and gives {@code tls}. The owner then sets
	 * {@code tlsCertificateCheck} to {@code false}, and the same test reaches the external system with the values of
	 * the connector.
	 */
	@Test
	void connectorTestGivesOkWhenTheOwnerSetsTlsCertificateCheckToFalseAfterAResultWithTls() {
		Connector connector = aConnectorOfANewOwner(externalSystem.httpsUrl());
		answerWithABodyOf(0);
		assertThat(resultOf(test(connector))).as("the result of the test with the check")
			.containsEntry("status", "down")
			.containsEntry("reason", "tls");
		assertThat(ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(), FIRST_ETAG,
				"{\"tlsCertificateCheck\": false}"))
			.as("the change of tlsCertificateCheck").hasStatusOk();

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test without the check")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
	}

	/** The external system answers the test operation with the status code 200 and a body of the size in bytes. */
	private static void answerWithABodyOf(int size) {
		byte[] body = new byte[size];
		Arrays.fill(body, (byte) 'a');
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(200).withBody(body)));
	}

	/** The result in the body of a test with the status code 200. */
	private static Map<String, Object> resultOf(MvcTestResult test) {
		assertThat(test).as("the test").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(test), "$");
	}

	/** {@link #aConnectorOfANewOwner(String, Consumer)} without more fields in the body of the make. */
	private Connector aConnectorOfANewOwner(String url) {
		return aConnectorOfANewOwner(url, body -> {
		});
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker, and its make of the connector {@code Status Prod}
	 * with the URL as the value of {@code url} and a protected value that occurs in no other place as {@code apiKey}.
	 *
	 * @param moreFields adds more fields to the body of the make, for example {@code timeoutSeconds}
	 */
	private Connector aConnectorOfANewOwner(String url, Consumer<ObjectNode> moreFields) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, STATUS_FILE_NAME,
				InvokerFiles.statusDesk(TEST_URL, true, ""));
		String apiKey = "Key-" + UUID.randomUUID();
		ObjectNode body = ConnectorRequests.body("Status Prod", invokerKey, Map.of("url", url, "apiKey", apiKey));
		moreFields.accept(body);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
		return new Connector(owner, key, apiKey);
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner  the logged-in owner of the connector and of its invoker
	 * @param key    the connector key
	 * @param apiKey the protected value of {@code apiKey}
	 */
	private record Connector(LoggedInUser owner, String key, String apiKey) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
