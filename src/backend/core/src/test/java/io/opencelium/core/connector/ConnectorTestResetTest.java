package io.opencelium.core.connector;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read and each list entry of a connector show the result of its last test in the field {@code test} only while
 * the connector and its invoker are as they were at that test. A change of the values, also a new value of a public or
 * of a protected item, a change of {@code timeoutSeconds} and a change of {@code tlsCertificateCheck} reset the result:
 * the read and the list then show {@code not-tested} with {@code null} as {@code testedAt}, {@code reason} and
 * {@code statusCode}. A change of the invoker resets the result too: a change of the full invoker, of its test
 * operation or of some parts of it, and an upload with {@code replace=true}. A new test after such a change gives a
 * result that the read and the list show again. Each connector compares the result with its own invoker: a change of
 * 1 invoker resets only the result of the connectors of that invoker. An OpenCelium user with the access level
 * {@code view} on the connector and no access level on the invoker also sees {@code not-tested} after a change of the
 * invoker. A change of only the connector name or of only the description, also with the same {@code timeoutSeconds}
 * in its body, a change of only the {@code limits}, a change of an ACL entry of the connector and a change of an ACL
 * entry of the invoker keep the result.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}. The invoker of the tests is
 * {@link InvokerFiles#statusDesk} with the optional public item {@code team}, and its test operation {@code getStatus}
 * is <code>GET {url}/status</code> with the header <code>X-Api-Key: {apiKey}</code>. Each connector has the URL of the
 * external system as its value of {@code url}, the default {@code timeoutSeconds} of 30 and the TLS certificate check
 * on. Each change of the invoker in the tests keeps the URL of the test operation, so the test after it reaches the
 * same accepted address.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorTestResetTest {

	private static final String STATUS_FILE_NAME = "status-desk.xml";

	/** The invoker name of {@link InvokerFiles#statusDesk}. */
	private static final String STATUS_INVOKER_NAME = "Status Desk";

	/** The file name of the upload of the second invoker of 1 owner. */
	private static final String SECOND_FILE_NAME = "status-desk-two.xml";

	/** The invoker name of the second invoker of 1 owner. */
	private static final String SECOND_INVOKER_NAME = "Status Desk Two";

	private static final String STATUS_PATH = "/status";

	private static final String TEST_URL = "{url}" + STATUS_PATH;

	/** The ID of the test operation of the invoker. */
	private static final String TEST_OPERATION = "getStatus";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String TEST = "$.test";

	/** The time limit of each connector of the tests: the default of the make. */
	private static final int DEFAULT_TIMEOUT_SECONDS = 30;

	/** The optional public item {@code team} of the invoker of the tests. */
	private static final String TEAM_ITEM = """

			    <item name="team" access="public"/>""";

	/** An optional public item that the upload with {@code replace=true} adds to the invoker. */
	private static final String REGION_ITEM = """

			    <item name="region" access="public"/>""";

	/** A whole second near the real time: a session JWT of the tests must be valid by the real time too. */
	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.SECONDS);

	private static final MutableClock CLOCK = new MutableClock(START);

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestResetTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@BeforeEach
	void resetTheClockAndTheExternalSystem() {
		CLOCK.set(START);
		externalSystem.server().resetAll();
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(ValueChange.class)
	void readAndListShowNotTestedWhenTheOwnerChangesAValueOfATestedConnector(ValueChange valueChange) {
		Connector connector = aTestedConnector();
		String body = switch (valueChange) {
			case PROTECTED_VALUE -> "{\"values\": {\"apiKey\": \"" + uniqueValue("Key") + "\"}}";
			case PUBLIC_VALUE -> "{\"values\": {\"team\": \"" + uniqueValue("Team") + "\"}}";
		};

		MvcTestResult change = ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, body);

		assertThat(change).as("the change of the values").hasStatusOk();
		assertNotTested("the read after the change of the values", resultAt(read(connector), TEST));
		assertNotTested("the list after the change of the values", listedResultOf(connector));
	}

	@Test
	void readAndListShowNotTestedWhenTheOwnerChangesTheTimeoutSecondsOfATestedConnector() {
		Connector connector = aTestedConnector();

		MvcTestResult change = ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, "{\"timeoutSeconds\": 10}");

		assertThat(change).as("the change of timeoutSeconds").hasStatusOk();
		MvcTestResult read = read(connector);
		assertThat(read).bodyJson().extractingPath("$.timeoutSeconds").as("timeoutSeconds of the read").isEqualTo(10);
		assertNotTested("the read after the change of timeoutSeconds", resultAt(read, TEST));
		assertNotTested("the list after the change of timeoutSeconds", listedResultOf(connector));
	}

	@Test
	void readAndListShowNotTestedWhenTheOwnerTurnsTheTlsCertificateCheckOffOnATestedConnector() {
		Connector connector = aTestedConnector();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, "{\"tlsCertificateCheck\": false}");

		assertThat(change).as("the change of tlsCertificateCheck").hasStatusOk();
		MvcTestResult read = read(connector);
		assertThat(read).bodyJson().extractingPath("$.tlsCertificateCheck").as("tlsCertificateCheck of the read")
			.isEqualTo(false);
		assertNotTested("the read after the change of tlsCertificateCheck", resultAt(read, TEST));
		assertNotTested("the list after the change of tlsCertificateCheck", listedResultOf(connector));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(InvokerChange.class)
	void readAndListShowNotTestedWhenTheInvokerOfATestedConnectorChanges(InvokerChange invokerChange) {
		Connector connector = aTestedConnector();

		changeTheInvoker(connector, invokerChange);

		assertNotTested("the read after the change of the invoker", resultAt(read(connector), TEST));
		assertNotTested("the list after the change of the invoker", listedResultOf(connector));
	}

	/**
	 * The second test is 1 minute after the first and gets 503, so the read and the list show the result of the second
	 * test and not the result of the first test.
	 */
	@Test
	void readAndListShowTheResultOfTheNewTestWhenTheOwnerTestsTheConnectorAgainAfterAnInvokerChange() {
		Connector connector = aTestedConnector();
		changeTheInvoker(connector, InvokerChange.TEST_OPERATION);
		assertNotTested("the read after the change of the invoker", resultAt(read(connector), TEST));
		CLOCK.advance(Duration.ofMinutes(1));
		answer(503);

		MvcTestResult test = test(connector);

		assertThat(test).as("the test after the change of the invoker").hasStatusOk();
		Instant testedAt = START.plus(Duration.ofMinutes(1));
		assertResult("the test after the change of the invoker", resultAt(test, "$"), "down", "status-code", 503,
				testedAt);
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
		assertResult("the read after the new test", resultAt(read(connector), TEST), "down", "status-code", 503,
				testedAt);
		assertResult("the list after the new test", listedResultOf(connector), "down", "status-code", 503, testedAt);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(FieldsChange.class)
	void readAndListKeepTheResultWhenTheOwnerChangesOnlyTheNameOrTheDescriptionOfATestedConnector(
			FieldsChange fieldsChange) {
		Connector connector = aTestedConnector();
		String body = switch (fieldsChange) {
			case NAME -> "{\"name\": \"Status Renamed\"}";
			case DESCRIPTION -> "{\"description\": \"The status of the desk.\"}";
			case NAME_AND_DESCRIPTION_WITH_THE_SAME_TIMEOUT_SECONDS -> "{\"name\": \"Status Renamed\", "
					+ "\"description\": \"The status of the desk.\", "
					+ "\"timeoutSeconds\": " + DEFAULT_TIMEOUT_SECONDS + "}";
		};

		MvcTestResult change = ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(), connector.key(),
				FIRST_ETAG, body);

		assertThat(change).as("the change of the fields").hasStatusOk();
		assertResult("the read after the change of the fields", resultAt(read(connector), TEST), "ok", null, 200,
				START);
		assertResult("the list after the change of the fields", listedResultOf(connector), "ok", null, 200, START);
	}

	@Test
	void readAndListKeepTheResultWhenTheOwnerSetsChangesAndRemovesTheLimitsOfATestedConnector() {
		Connector connector = aTestedConnector();
		List<String> bodies = List.of("{\"limits\": {\"pace\": {\"requests\": 60, \"seconds\": 60}}}",
				"{\"limits\": {\"pace\": {\"requests\": 10, \"seconds\": 1}}}", "{\"limits\": null}");

		for (String body : bodies) {
			MvcTestResult change = ConnectorRequests.changeFields(mvc, connector.owner().sessionJwt(),
					connector.key(), ConnectorRequests.etagOf(read(connector)), body);

			assertThat(change).as("the change to %s", body).hasStatusOk();
			assertResult("the change to " + body, resultAt(change, TEST), "ok", null, 200, START);
			assertResult("the read after the change to " + body, resultAt(read(connector), TEST), "ok", null, 200,
					START);
			assertResult("the list after the change to " + body, listedResultOf(connector), "ok", null, 200, START);
		}
	}

	@Test
	void readAndListKeepTheResultWhenTheOwnerSharesATestedConnector() {
		Connector connector = aTestedConnector();

		MvcTestResult share = ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareWithEveryoneBody("view"));

		assertThat(share).as("the share with everyone at view").hasStatusOk();
		assertResult("the read after the share", resultAt(read(connector), TEST), "ok", null, 200, START);
		assertResult("the list after the share", listedResultOf(connector), "ok", null, 200, START);
	}

	/**
	 * The owner has 2 tested connectors, each on its own invoker. Only the invoker of the first connector changes, so
	 * only the first connector shows {@code not-tested}, and the second keeps the result of its test.
	 */
	@Test
	void readAndListShowNotTestedOnlyForTheConnectorOfTheChangedInvokerWhenOneOfTwoInvokersOfTheOwnerChanges() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		Connector changed = aTestedConnector(owner, STATUS_FILE_NAME, STATUS_INVOKER_NAME, "Status Prod");
		Connector unchanged = aTestedConnector(owner, SECOND_FILE_NAME, SECOND_INVOKER_NAME, "Status Second");
		assertThat(unchanged.invokerKey()).as("the invoker key of the second connector")
			.isNotEqualTo(changed.invokerKey());

		changeTheInvoker(changed, InvokerChange.TEST_OPERATION);

		MvcTestResult list = list(owner);
		assertResult("the read of the connector of the other invoker", resultAt(read(unchanged), TEST), "ok", null,
				200, START);
		assertResult("the list entry of the connector of the other invoker", listedResultOf(list, unchanged), "ok",
				null, 200, START);
		assertNotTested("the read of the connector of the changed invoker", resultAt(read(changed), TEST));
		assertNotTested("the list entry of the connector of the changed invoker", listedResultOf(list, changed));
	}

	/**
	 * The owner shares the tested connector at {@code view} with another OpenCelium user, who has no access level on
	 * the invoker. After a change of the invoker by the owner, that OpenCelium user sees {@code not-tested} too.
	 */
	@Test
	void readAndListOfAUserWithViewShowNotTestedWhenTheOwnerChangesTheInvokerThatTheUserHasNoAccessTo() {
		Connector connector = aTestedConnector();
		LoggedInUser viewer = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		assertThat(ConnectorRequests.share(mvc, connector.owner().sessionJwt(), connector.key(),
				InvokerRequests.shareBody(usernameOf(viewer), "view")))
			.as("the share of the connector at view").hasStatusOk();
		assertThat(InvokerRequests.read(mvc, viewer.sessionJwt(), connector.invokerKey()))
			.as("the read of the invoker by the user with view on the connector").hasStatus(HttpStatus.NOT_FOUND);
		assertResult("the read of the user with view before the change of the invoker",
				resultAt(read(viewer, connector), TEST), "ok", null, 200, START);

		changeTheInvoker(connector, InvokerChange.TEST_OPERATION);

		assertNotTested("the read of the user with view after the change of the invoker",
				resultAt(read(viewer, connector), TEST));
		assertNotTested("the list of the user with view after the change of the invoker",
				listedResultOf(list(viewer), connector));
	}

	/**
	 * A share of the invoker changes an ACL entry of the invoker and not its content, so the invoker keeps its revision
	 * number.
	 */
	@Test
	void readAndListKeepTheResultWhenTheOwnerSharesTheInvokerOfATestedConnector() {
		Connector connector = aTestedConnector();
		String invokerEtag = InvokerChanges.read(mvc, connector.owner(), connector.invokerKey()).etag();

		MvcTestResult share = InvokerRequests.share(mvc, connector.owner().sessionJwt(), connector.invokerKey(),
				InvokerRequests.shareWithEveryoneBody("view"));

		assertThat(share).as("the share of the invoker with everyone at view").hasStatusOk();
		assertThat(InvokerChanges.read(mvc, connector.owner(), connector.invokerKey()).etag())
			.as("the header ETag of the invoker after the share").isEqualTo(invokerEtag);
		assertResult("the read after the share of the invoker", resultAt(read(connector), TEST), "ok", null, 200,
				START);
		assertResult("the list after the share of the invoker", listedResultOf(connector), "ok", null, 200, START);
	}

	/**
	 * Changes the invoker of the connector as its owner, which must succeed. Each change keeps the URL of the test
	 * operation and gives no new required item.
	 */
	private void changeTheInvoker(Connector connector, InvokerChange invokerChange) {
		LoggedInUser owner = connector.owner();
		String invokerKey = connector.invokerKey();
		switch (invokerChange) {
			case FULL_INVOKER -> {
				InvokerChanges.Read read = InvokerChanges.read(mvc, owner, invokerKey);
				assertThat(InvokerRequests.change(mvc, owner.sessionJwt(), invokerKey, read.etag(),
						InvokerChanges.withDescription(read.body(), "The status of the desk.")))
					.as("the change of the full invoker").hasStatusOk();
			}
			case TEST_OPERATION -> {
				InvokerChanges.Read read = InvokerChanges.read(mvc, owner, invokerKey);
				ObjectNode operation = (ObjectNode) InvokerChanges.jsonOf(read.body()).get("operations").get(0)
					.deepCopy();
				assertThat(operation.get("id").asString()).as("the ID of the operation").isEqualTo(TEST_OPERATION);
				operation.put("name", "Get the status now");
				assertThat(InvokerRequests.changeOperation(mvc, owner.sessionJwt(), invokerKey, TEST_OPERATION,
						read.etag(), operation.toString()))
					.as("the change of the test operation").hasStatusOk();
			}
			case INVOKER_PARTS -> {
				InvokerChanges.Read read = InvokerChanges.read(mvc, owner, invokerKey);
				assertThat(InvokerRequests.patch(mvc, owner.sessionJwt(), invokerKey, read.etag(),
						"{\"description\": \"The status of the desk.\"}"))
					.as("the change of some parts of the invoker").hasStatusOk();
			}
			case UPLOAD_WITH_REPLACE -> {
				MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
						InvokerRequests.xmlFile(STATUS_FILE_NAME,
								InvokerFiles.statusDesk(TEST_URL, true, TEAM_ITEM + REGION_ITEM)));
				assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload")
					.containsExactly(invokerKey);
				assertThat(JsonPath.<String>read(LoginRequests.bodyOf(replace), "$[0].result"))
					.as("the result of the upload").isEqualTo("replaced");
			}
		}
	}

	/** The external system answers the test operation with the status code and no body. */
	private static void answer(int statusCode) {
		externalSystem.server()
			.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
	}

	/** The result is {@code not-tested}, with {@code null} as the time, the reason and the status code. */
	private static void assertNotTested(String description, Map<String, Object> result) {
		assertThat(result).as("the result of %s", description)
			.containsEntry("status", "not-tested")
			.containsEntry("testedAt", null)
			.containsEntry("reason", null)
			.containsEntry("statusCode", null);
	}

	/**
	 * The result has the status, the reason and the status code, and {@code testedAt} is the instant in ISO 8601 with
	 * the offset of UTC.
	 */
	private static void assertResult(String description, Map<String, Object> result, String status, String reason,
			Integer statusCode, Instant testedAt) {
		assertThat(result).as("the result of %s", description)
			.containsEntry("status", status)
			.containsEntry("reason", reason)
			.containsEntry("statusCode", statusCode)
			.containsKey("testedAt");
		assertThat(result.get("testedAt")).as("testedAt of %s", description).isInstanceOf(String.class);
		OffsetDateTime time = OffsetDateTime.parse((String) result.get("testedAt"));
		assertThat(time.getOffset()).as("the offset of testedAt of %s", description).isEqualTo(ZoneOffset.UTC);
		assertThat(time.toInstant()).as("testedAt of %s", description).isEqualTo(testedAt);
	}

	/** The JSON object at the path of the body of the response. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> resultAt(MvcTestResult response, String path) {
		Object result = JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS))
			.parse(LoginRequests.bodyOf(response))
			.read(path);
		assertThat(result).as("the result at %s", path).isInstanceOf(Map.class);
		return (Map<String, Object>) result;
	}

	/** The field {@code test} of the entry of the connector in the list of its owner. */
	private Map<String, Object> listedResultOf(Connector connector) {
		return listedResultOf(list(connector.owner()), connector);
	}

	/** The list of the connectors that the OpenCelium user can see, which must succeed. */
	private MvcTestResult list(LoggedInUser user) {
		MvcTestResult list = ConnectorRequests.list(mvc, user.sessionJwt());
		assertThat(list).as("the list").hasStatusOk();
		return list;
	}

	/** The field {@code test} of the entry of the connector in the list. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> listedResultOf(MvcTestResult list, Connector connector) {
		List<Object> results = JsonPath.read(LoginRequests.bodyOf(list),
				"$[?(@.key == '" + connector.key() + "')].test");
		assertThat(results).as("the field test of the entry of the connector").hasSize(1);
		assertThat(results.get(0)).as("the field test of the entry of the connector").isInstanceOf(Map.class);
		return (Map<String, Object>) results.get(0);
	}

	/**
	 * A connector of a new owner with the result {@code ok} of a test at {@link #START}, which the read shows, and an
	 * external system without a record of the request of that test.
	 */
	private Connector aTestedConnector() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		return aTestedConnector(owner, STATUS_FILE_NAME, STATUS_INVOKER_NAME, "Status Prod");
	}

	/**
	 * {@link #aTestedConnector()} for the owner, with the connector name, on a new upload of the invoker of the tests
	 * with the file name and the invoker name.
	 */
	private Connector aTestedConnector(LoggedInUser owner, String fileName, String invokerName,
			String connectorName) {
		String invokerKey = InvokerChanges.upload(mvc, owner, fileName, statusInvoker(invokerName));
		String apiKey = uniqueValue("Key");
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body(connectorName, invokerKey, Map.of("url", externalSystem.url(), "apiKey", apiKey)).toString()));
		Connector connector = new Connector(owner, invokerKey, key, apiKey);
		answer(200);
		MvcTestResult test = test(connector);
		assertThat(test).as("the first test").hasStatusOk();
		assertResult("the first test", resultAt(test, "$"), "ok", null, 200, START);
		assertResult("the read after the first test", resultAt(read(connector), TEST), "ok", null, 200, START);
		externalSystem.server().resetRequests();
		return connector;
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/** The read of the connector by its owner, which must succeed. */
	private MvcTestResult read(Connector connector) {
		return read(connector.owner(), connector);
	}

	/** The read of the connector by the OpenCelium user, which must succeed. */
	private MvcTestResult read(LoggedInUser user, Connector connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, user.sessionJwt(), connector.key());
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read;
	}

	/** The invoker file of the tests with the invoker name in place of {@value #STATUS_INVOKER_NAME}. */
	private static String statusInvoker(String invokerName) {
		String file = InvokerFiles.statusDesk(TEST_URL, true, TEAM_ITEM);
		String name = "<name>" + STATUS_INVOKER_NAME + "</name>";
		assertThat(file.split(Pattern.quote(name), -1)).as("the parts around the invoker name").hasSize(2);
		return file.replace(name, "<name>" + invokerName + "</name>");
	}

	/** The username of the OpenCelium user as the database holds it, for the body of a share. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String uniqueValue(String prefix) {
		return prefix + "-" + UUID.randomUUID();
	}

	/** A change of the values of a connector that changes 1 value. */
	enum ValueChange {

		/** A new value of the protected item {@code apiKey}. */
		PROTECTED_VALUE,

		/** A value of the public item {@code team}, which had no value. */
		PUBLIC_VALUE

	}

	/** A change of the fields of a connector that changes neither {@code timeoutSeconds} nor a value. */
	enum FieldsChange {

		/** A new connector name only. */
		NAME,

		/** A new description only. */
		DESCRIPTION,

		/** A new connector name and a new description, with the {@code timeoutSeconds} that the connector has. */
		NAME_AND_DESCRIPTION_WITH_THE_SAME_TIMEOUT_SECONDS

	}

	/** A change of the invoker of a connector by its owner. */
	enum InvokerChange {

		/** A change of the full invoker with a new description. */
		FULL_INVOKER,

		/** A change of the test operation with a new operation name. */
		TEST_OPERATION,

		/** A change of some parts of the invoker: a new description. */
		INVOKER_PARTS,

		/** An upload with {@code replace=true} of the invoker file with 1 more optional public item. */
		UPLOAD_WITH_REPLACE

	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner      the logged-in owner of the connector and of its invoker
	 * @param invokerKey the invoker key
	 * @param key        the connector key
	 * @param apiKey     the protected value of {@code apiKey}
	 */
	private record Connector(LoggedInUser owner, String invokerKey, String key, String apiKey) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
