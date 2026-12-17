package io.opencelium.core.connector.test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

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
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A connector test sends the value of each computed item of the invoker. The value is the text of the item with the
 * value of each item that a placeholder names, and with {@code encode="base64"} the Base64 form (RFC 4648, section 4)
 * of the UTF-8 bytes of that text. A placeholder of an item without a value gives an empty text. No response and no
 * log line holds the value of a computed item or a protected value.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}. The invoker of the tests is
 * {@link InvokerFiles#basicDesk()}: its test operation {@code getStatus} is <code>GET {url}/status</code> with the
 * header <code>Authorization: Basic {basicAuth}</code>, where {@code basicAuth} is <code>{username}:{password}</code>
 * with {@code encode="base64"}, and the header <code>X-Account: {account}</code>, where {@code account} is
 * <code>{username}@{realm}</code>. Each connector has the URL of the external system as its value of {@code url}, a
 * public value of {@code username} and a protected value of {@code password} that occur in no other place, and no
 * value of {@code realm}. The protected value has characters outside ASCII, so the Base64 form of its UTF-8 bytes
 * differs from the Base64 form of its bytes in a character set of 1 byte.
 * <p>
 * A sequence of computed items, in which each item names the next one, has 100 computed items or less. The Request
 * Builder refuses a longer sequence with an exception whose message holds no value, so the test sends no request and
 * keeps the stored result. Nothing in core handles the exception, so the real server gives the status code 500. The
 * invoker of that test is {@link InvokerFiles#computedItemSequence(int)}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestComputedItemTest {

	private static final String BASIC_FILE_NAME = "basic-desk.xml";

	private static final String SEQUENCE_FILE_NAME = "sequence-desk.xml";

	/** The number of computed items in a sequence that is 1 item longer than the limit. */
	private static final int TOO_LONG_SEQUENCE = 101;

	private static final String STATUS_PATH = "/status";

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestComputedItemTest.class, () -> dataDir);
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
	void connectorTestSendsTheBase64OfTheComputedValueWhenAComputedItemHasEncodeBase64() {
		Connector connector = aConnectorOfANewOwner();
		answer(200);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").as("the status of the test").isEqualTo("ok");
		assertThat(headerAtTheExternalSystem("Authorization")).as("the header Authorization at the external system")
			.isEqualTo("Basic " + connector.basicAuth());
	}

	/** {@code account} names {@code realm}, which has no value. */
	@Test
	void connectorTestSendsAnEmptyTextForAPlaceholderOfAComputedItemWhenItsItemHasNoValue() {
		Connector connector = aConnectorOfANewOwner();
		answer(200);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(headerAtTheExternalSystem("X-Account")).as("the header X-Account at the external system")
			.isEqualTo(connector.username() + "@");
	}

	/**
	 * The external system got the value of the computed item, and it answers with the status code. The test, the read
	 * and the list of the owner show neither the value nor the protected value that it holds, and no log line does.
	 */
	@ParameterizedTest(name = "status code {0}")
	@ValueSource(ints = { 200, 401 })
	void connectorTestShowsNoComputedValueAndNoProtectedValueInAResponseOrTheLogWhenTheTestSendsAComputedItem(
			int statusCode, CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner();
		answer(statusCode);

		MvcTestResult test = test(connector);
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());

		assertThat(headerAtTheExternalSystem("Authorization")).as("the header Authorization at the external system")
			.isEqualTo("Basic " + connector.basicAuth());
		assertThat(test).as("the test").hasStatusOk();
		assertThat(read).as("the read").hasStatusOk();
		assertThat(list).as("the list").hasStatusOk();
		String[] hidden = { connector.basicAuth(), connector.password(), connector.passwordMarker() };
		Map<String, MvcTestResult> responses = Map.of("the test", test, "the read", read, "the list", list);
		responses.forEach((name, response) -> {
			assertThat(LoginRequests.bodyOf(response)).as("the body of %s", name).doesNotContain(hidden);
			assertThat(headerValuesOf(response)).as("the headers of %s", name).doesNotContain(hidden);
		});
		assertThat(output.getAll()).as("the log").doesNotContain(hidden);
	}

	/**
	 * The header of the test operation names the first of 101 computed items, in which each item names the next one.
	 * The exception of the test, or a cause of it, is the refusal of the Request Builder. The external system gets no
	 * request, the read shows the stored result of a connector without a test, and no message of the exception and no
	 * log line holds a value of the connector.
	 */
	@Test
	void connectorTestFailsAndSendsNoRequestWhenASequenceOf101ComputedItemsEachNameTheNextOne(
			CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(SEQUENCE_FILE_NAME,
				InvokerFiles.computedItemSequence(TOO_LONG_SEQUENCE));
		answer(200);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasFailed();
		List<Throwable> causes = causesOf(test.getUnresolvedException());
		assertThat(causes).as("the exception of the test and its causes")
			.hasAtLeastOneElementOfType(IllegalArgumentException.class);
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests at the external system")
			.isEmpty();
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(read).as("the read").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.test.status").as("the status of the stored result")
			.isEqualTo("not-tested");
		String plainValue = connector.username() + ":" + connector.password();
		String[] hidden = { plainValue, connector.password(), connector.passwordMarker() };
		causes.forEach(cause -> assertThat(String.valueOf(cause.getMessage())).as("the message of %s", cause.getClass())
			.doesNotContain(hidden));
		assertThat(output.getAll()).as("the log").doesNotContain(hidden);
	}

	/** The exception and each cause of it, in order. */
	private static List<Throwable> causesOf(Throwable exception) {
		List<Throwable> causes = new ArrayList<>();
		for (Throwable cause = exception; cause != null && !causes.contains(cause); cause = cause.getCause()) {
			causes.add(cause);
		}
		return causes;
	}

	/** The external system answers the test operation with the status code and no body. */
	private static void answer(int statusCode) {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
	}

	/** The value of the header in the 1 request of the test operation that the external system got. */
	private static String headerAtTheExternalSystem(String name) {
		List<LoggedRequest> requests = externalSystem.server().findAll(getRequestedFor(urlPathEqualTo(STATUS_PATH)));
		assertThat(requests).as("the requests of the test operation at the external system").hasSize(1);
		return requests.get(0).getHeader(name);
	}

	/** The value of each header of the response, 1 line for each value. */
	private static String headerValuesOf(MvcTestResult response) {
		List<String> values = new ArrayList<>();
		response.getResponse().getHeaderNames()
			.forEach(name -> values.addAll(response.getResponse().getHeaders(name)));
		return String.join("\n", values);
	}

	/**
	 * A new OpenCelium user, logged in, its upload of {@link InvokerFiles#basicDesk()}, and its connector
	 * {@code Basic Prod} with the URL of the external system as {@code url}, new values of {@code username} and
	 * {@code password}, and no value of {@code realm}.
	 */
	private Connector aConnectorOfANewOwner() {
		return aConnectorOfANewOwner(BASIC_FILE_NAME, InvokerFiles.basicDesk());
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker file, which has the items {@code url},
	 * {@code username} and {@code password}, and its connector {@code Basic Prod} with the URL of the external system
	 * as {@code url} and new values of {@code username} and {@code password}.
	 */
	private Connector aConnectorOfANewOwner(String fileName, String file) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, fileName, file);
		String username = "user-" + UUID.randomUUID();
		String passwordMarker = UUID.randomUUID().toString();
		Map<String, String> values = new HashMap<>();
		values.put("url", externalSystem.url());
		values.put("username", username);
		values.put("password", Connector.passwordOf(passwordMarker));
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Basic Prod", invokerKey, values).toString()));
		return new Connector(owner, key, username, passwordMarker);
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner          the logged-in owner of the connector and of its invoker
	 * @param key            the connector key
	 * @param username       the public value of {@code username}
	 * @param passwordMarker the random part of the protected value of {@code password}, in ASCII only, so that a check
	 *                       of the log finds it also when the log writes the characters outside ASCII in another way
	 */
	private record Connector(LoggedInUser owner, String key, String username, String passwordMarker) {

		/** The protected value of {@code password} with the marker: characters outside ASCII and the marker. */
		static String passwordOf(String passwordMarker) {
			return "Pässwört-" + passwordMarker;
		}

		/** The protected value of {@code password}. */
		String password() {
			return passwordOf(passwordMarker);
		}

		/**
		 * The value of {@code basicAuth}: the Base64 form of the UTF-8 bytes of the username, a colon and the
		 * password.
		 */
		String basicAuth() {
			return Base64.getEncoder().encodeToString((username + ":" + password()).getBytes(StandardCharsets.UTF_8));
		}

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
