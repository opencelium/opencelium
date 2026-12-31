package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.time.Duration;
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
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A connector test applies the limits of the connector and gives the status code 200 with the result. When the full
 * response does not come in {@code timeoutSeconds}, also when the status and the headers came in time, the result is
 * {@code down} with the reason {@code timeout}. A response body larger than 10 MB gives {@code down} with
 * {@code too-large}, and a body of 10 MB or less is read. When an error condition reads the body, the limit is 2 MB. A
 * request of more than 1 MB gives {@code down} with {@code incorrect-value}, and core does not send it. An unknown host name gives {@code down} with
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

	/** The invoker of the tests. */
	private static final String INVOKER = InvokerFiles.statusDesk(TEST_URL, true, "");

	/** The invoker whose test operation has an error condition that reads the full body and never applies. */
	private static final String WITH_AN_ERROR_CONDITION = INVOKER.replace("<response status=\"200\"/>",
			"<response status=\"200\"><errorIf contains=\"no such text\"/></response>");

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

	/** The largest body that an error condition reads: 2 MB. */
	private static final int LARGEST_READ_BODY = 2 * 1024 * 1024;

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
	void connectorTestGivesOkWhenAnErrorConditionReadsABodyOf2Mb() {
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), WITH_AN_ERROR_CONDITION, _ -> {
		});
		answerWithABodyOf(LARGEST_READ_BODY);

		assertThat(resultOf(test(connector))).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
	}

	@Test
	void connectorTestGivesDownWithTooLargeWhenAnErrorConditionReadsABodyLargerThan2Mb() {
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), WITH_AN_ERROR_CONDITION, _ -> {
		});
		answerWithABodyOf(LARGEST_READ_BODY + 1);

		assertThat(resultOf(test(connector))).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "too-large")
			.containsEntry("statusCode", 200);
	}

	/** The request has a little less than 1 MB with its URL and its headers. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsBelow1Mb")
	void connectorTestGivesOkAndSendsTheRequestWhenTheRequestHasLessThan1Mb(String form, String invoker, String value) {
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), invoker, body -> setTheText(body, value));
		externalSystem.server().stubFor(post(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));

		assertThat(resultOf(test(connector))).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null);
	}

	static Stream<Arguments> requestsBelow1Mb() {
		return Stream.of(arguments("values of the connector", withABody("{text}".repeat(5)), "v".repeat(209_000)),
				arguments("a fixed text of the invoker", withABody("f".repeat(1_045_000)), "v"));
	}

	/** Each request has a little more than 1 MB. The values of the last one have less, and their escapes take the rest. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsAbove1Mb")
	void connectorTestGivesDownWithIncorrectValueAndSendsNoRequestWhenTheRequestHasMoreThan1Mb(String form,
			String invoker, String value) {
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), invoker, body -> setTheText(body, value));

		assertThat(resultOf(test(connector))).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "incorrect-value")
			.containsEntry("statusCode", null);
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
	}

	static Stream<Arguments> requestsAbove1Mb() {
		return Stream.of(arguments("values of the connector", withABody("{text}".repeat(5)), "v".repeat(210_000)),
				arguments("a fixed text of the invoker", withABody("f".repeat(1_049_000)), "v"),
				arguments("values with escapes", withABody("{text}".repeat(5)), "\"".repeat(105_000)));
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

	/**
	 * Each request gets a refusal with a wait of 1 hour. So the first run can only send its request because the refusal of
	 * the connector test starts no wait, and the second run waits after the refusal of the first one.
	 */
	@Test
	void connectorTestStartsNoWaitAndSendsItsRequestInTheWaitOfARunWhenTheExternalSystemRefusesEachRequest() {
		Connector connector = aConnectorOfANewOwner(externalSystem.url());
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));
		String workflow = aWorkflowWith(connector);

		assertRefused(test(connector));
		assertThat(RunRequests.startAndAwaitTheEnd(mvc, connector.owner().sessionJwt(), workflow))
			.as("the run after the connector test").containsEntry("state", "failed");
		assertThat(requestsOfTheExternalSystem()).as("the requests of the test and of the first run").isEqualTo(2);

		String waiting = RunRequests.runOf(RunRequests.start(mvc, connector.owner().sessionJwt(), workflow));
		await().during(Duration.ofSeconds(3))
			.atMost(Duration.ofSeconds(10))
			.untilAsserted(() -> assertThat(requestsOfTheExternalSystem()).as("the requests in the wait of the second run")
				.isEqualTo(2));
		assertRefused(test(connector));
		assertThat(requestsOfTheExternalSystem()).as("the requests after the second connector test").isEqualTo(3);

		RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), waiting);
		assertThat(RunRequests.awaitTheEnd(mvc, waiting)).as("the second run").containsEntry("state", "stopped");
	}

	/** The usual result of the status code: a refusal does not change it. */
	private static void assertRefused(MvcTestResult test) {
		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "down")
			.containsEntry("reason", "status-code")
			.containsEntry("statusCode", 429)
			.containsEntry("message", "The request \"Get the status\" got the status code 429. Examine the values of url and"
					+ " apiKey.");
	}

	private static int requestsOfTheExternalSystem() {
		return externalSystem.server().findAll(anyRequestedFor(anyUrl())).size();
	}

	private String aWorkflowWith(Connector connector) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, connector.owner().sessionJwt(), """
				{ "name": "Sync %s",
				  "draft": {
				    "nodes": { "getStatus_1": { "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/status",
				      "request": { "header": { "X-Api-Key": "{apiKey}" } } } },
				    "order": [ { "alias": "getStatus_1" } ] } }
				""".formatted(UUID.randomUUID(), connector.key())));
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

	/** The invoker of the tests with a {@code POST} request that has the text in the field {@code note} of its body. */
	private static String withABody(String text) {
		return INVOKER.replace("<item name=\"apiKey\"", "<item name=\"text\" access=\"public\"/><item name=\"apiKey\"")
			.replace("method=\"GET\"", "method=\"POST\"")
			.replace("</headers>", "</headers><body contentType=\"application/json\" type=\"object\">"
					+ "<field name=\"note\" type=\"string\">" + text + "</field></body>");
	}

	/** Gives the public item {@code text} its value; an invoker without this item gets no value. */
	private static void setTheText(ObjectNode body, String value) {
		((ObjectNode) body.get("values")).put("text", value);
	}

	/** {@link #aConnectorOfANewOwner(String, Consumer)} without more fields in the body of the make. */
	private Connector aConnectorOfANewOwner(String url) {
		return aConnectorOfANewOwner(url, body -> {
		});
	}

	/** {@link #aConnectorOfANewOwner(String, String, Consumer)} with the invoker of the tests. */
	private Connector aConnectorOfANewOwner(String url, Consumer<ObjectNode> moreFields) {
		return aConnectorOfANewOwner(url, INVOKER, moreFields);
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker, and its make of the connector {@code Status Prod}
	 * with the URL as the value of {@code url} and a protected value that occurs in no other place as {@code apiKey}.
	 *
	 * @param invoker    the invoker file
	 * @param moreFields adds more fields to the body of the make, for example {@code timeoutSeconds}
	 */
	private Connector aConnectorOfANewOwner(String url, String invoker, Consumer<ObjectNode> moreFields) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, STATUS_FILE_NAME, invoker);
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
