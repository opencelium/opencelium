package io.opencelium.core.connector;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.jayway.jsonpath.JsonPath;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The accepted addresses of a connector are the addresses of each operation and each authentication step of its
 * invoker, each address 1 time. An address is the scheme, the host and the port of a request URL, with the default port
 * of the scheme when the URL has none, and the read shows it as {@code scheme://host:port}. A URL whose scheme, host or
 * port has a protected or a private item gives no address. The placeholders of all URLs together, in the order of the
 * invoker, give 10,485,760 characters of public values or less: the URL that goes above this limit and each URL after
 * it give no address. The make sets the accepted addresses from the values that
 * core keeps, also from the default value of a public item, and the response of the make and each read show them in
 * the field {@code addresses}.
 * <p>
 * A change of the invoker does not change them, also when it marks the item of the host as protected: the read then
 * masks the value of the item and still shows the address. A change of the values without {@code acceptAddresses} keeps
 * them, also with a new public value in the URL. A change of the values with {@code "acceptAddresses": true} sets them
 * again, from the invoker as it is now and from the values after the change. The owner gives no kept credential again
 * for it. Another OpenCelium user, for example the tenant admin, who sends an acceptance without a changed value must give
 * each kept credential again only when the acceptance gives a new accepted address, else core refuses the change with
 * 400 and {@code kept-credential} on that item and keeps nothing. Such an acceptance that gives no new accepted address
 * needs no kept credential. A change of a value by such an OpenCelium user needs each kept credential again in any
 * case.
 * <p>
 * The invoker of most tests has 1 operation with the URL {@code http://{host}/status}, the public items {@code host},
 * required, and {@code team}, and the protected item {@code apiKey}, required. Its change gives the operation the URL
 * {@code https://api.example.net/status}. The default admin of the setup has the role {@code ADMIN} and is the tenant
 * admin; the other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorAddressesTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String STATUS_FILE_NAME = "status-desk.xml";

	/** The URL of the operation of {@link #STATUS_DESK}. */
	private static final String STATUS_URL = "http://{host}/status";

	/** The URL of the operation after the change of the invoker. */
	private static final String CHANGED_URL = "https://api.example.net/status";

	/** The item {@code host} of {@link #STATUS_DESK}. */
	private static final String PUBLIC_HOST_ITEM = "<item name=\"host\" access=\"public\" required=\"true\"/>";

	private static final String PROTECTED_HOST_ITEM = "<item name=\"host\" access=\"protected\" required=\"true\"/>";

	/** The value of {@code host} at the make. */
	private static final String HOST = "localhost:8080";

	/** The accepted address of the make with {@value #HOST}. */
	private static final String MADE_ADDRESS = "http://localhost:8080";

	/** The address of {@value #CHANGED_URL}. */
	private static final String CHANGED_ADDRESS = "https://api.example.net:443";

	private static final String OTHER_HOST = "localhost:9090";

	/** The address of the URL of the operation with {@value #OTHER_HOST}. */
	private static final String OTHER_HOST_ADDRESS = "http://localhost:9090";

	private static final String INVALID_CODE = "invalid-connector";

	/** An invoker with 1 operation on the host of a public item. */
	private static final String STATUS_DESK = """
			<invoker formatVersion="1">
			  <name>Status Desk</name>
			  <config>
			    <item name="host" access="public" required="true"/>
			    <item name="team" access="public"/>
			    <item name="apiKey" access="protected" required="true"/>
			  </config>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="http://{host}/status">
			        <headers>
			          <header name="X-Api-Key">{apiKey}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/**
	 * An invoker with requests on several hosts: the authentication step {@code login} on the host of the public item
	 * {@code authHost} with the default value {@code auth.example.com}; the operations {@code getStatus} and
	 * {@code getStatusDetail} on the host of the public item {@code host}, the second with the scheme in upper case;
	 * {@code listFiles} on a fixed host with a port and the protected item {@code apiKey} in its path; and
	 * {@code listUsers} with {@code apiKey} in its host.
	 */
	private static final String MULTI_HOST_DESK = """
			<invoker formatVersion="1">
			  <name>Multi Host Desk</name>
			  <config>
			    <item name="host" access="public" required="true"/>
			    <item name="authHost" access="public">auth.example.com</item>
			    <item name="apiKey" access="protected" required="true"/>
			    <item name="session" access="private">{#login.body.$.session}</item>
			  </config>
			  <authentication>
			    <operation id="login">
			      <request method="POST" url="https://{authHost}/login">
			        <headers>
			          <header name="X-Api-Key">{apiKey}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </authentication>
			  <operations test="getStatus">
			    <operation id="getStatus" name="Get the status">
			      <request method="GET" url="http://{host}/status">
			        <headers>
			          <header name="Session">{session}</header>
			        </headers>
			      </request>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			    <operation id="getStatusDetail" name="Get the status detail">
			      <request method="GET" url="HTTP://{host}/status/detail"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			    <operation id="listFiles" name="List the files">
			      <request method="GET" url="https://files.example.com:8443/{apiKey}/files"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			    <operation id="listUsers" name="List the users">
			      <request method="GET" url="https://{apiKey}.example.com/users"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** The length of the text of {@code team} at the make with {@link #bulkDesk}; the body stays below 256 KB. */
	private static final int BULK_TEAM_LENGTH = 250_000;

	/** The address of the operation {@code getBulkStatus1} of {@link #bulkDesk}. */
	private static final String FIRST_BULK_ADDRESS = "https://bulk-1.example.com:443";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorAddressesTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void makeGivesTheAddressWithThePortOfTheHostItemWhenTheOwnerMakesAConnector() {
		Owner owner = anOwnerWithTheStatusInvoker();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.user().sessionJwt(), ConnectorRequests
			.body("Status Prod", owner.invokerKey(), Map.of("host", HOST, "apiKey", secretValue())).toString());

		String key = ConnectorRequests.keyOf(make);
		assertAddresses("the make", make, MADE_ADDRESS);
		assertAddresses("the read", read(owner, key), MADE_ADDRESS);
	}

	/**
	 * The make does not give {@code authHost}, so its default value gives the host of the authentication step. 2
	 * operations have the same address, and {@code listUsers} has none.
	 */
	@Test
	void readShowsTheAddressOfEachOperationAndEachAuthenticationStepOnceWhenTheInvokerHasSeveralHosts() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "multi-host-desk.xml", MULTI_HOST_DESK);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Multi Prod", invokerKey, Map.of("host", HOST, "apiKey", secretValue())).toString()));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertAddresses("the read", read, MADE_ADDRESS, "https://auth.example.com:443",
				"https://files.example.com:8443");
	}

	/**
	 * The URL of {@code getBulkStatus1} names {@code team} 42 times, so it gives 10,500,000 characters: more than the
	 * limit of 10,485,760, which 41 times would not reach. The make keeps the connector with the address of
	 * {@code getStatus}, and that URL gives no address. No log line holds a part of the text of {@code team}.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void makeGivesNoAddressForAUrlWhenItsPublicValuesHaveMoreCharactersThanTheLimit(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "bulk-desk.xml", bulkDesk(42));
		String marker = secretValue();
		String team = marker + "t".repeat(BULK_TEAM_LENGTH - marker.length());

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Bulk Prod", invokerKey, Map.of("host", HOST, "team", team, "apiKey", secretValue())).toString());

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertAddresses("the make", make, MADE_ADDRESS);
		assertThat(output.getAll()).as("the log of the make").doesNotContain(marker);
	}

	/**
	 * The URL of each of the 2 bulk operations names {@code team} 21 times, so each gives 5,250,000 characters: below
	 * the limit alone, but above it together. The make counts the public values of all URLs together, in the order of
	 * the invoker, so {@code getBulkStatus2} gets no address.
	 */
	@Test
	void makeGivesNoAddressForTheUrlAboveTheLimitWhenThePublicValuesOfAllUrlsGiveMoreThanTheLimitTogether() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "bulk-desk.xml", bulkDesk(21, 21));

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Bulk Prod", invokerKey,
						Map.of("host", HOST, "team", "t".repeat(BULK_TEAM_LENGTH), "apiKey", secretValue()))
					.toString());

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertAddresses("the make", make, MADE_ADDRESS, FIRST_BULK_ADDRESS);
	}

	@Test
	void readShowsTheAddressOfTheMakeWhenTheInvokerChangesToANewAddress() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);

		changeTheUrlOfTheInvoker(owner, CHANGED_URL);

		assertAddresses("the read after the change of the invoker", read(owner, key), MADE_ADDRESS);
	}

	/**
	 * The connector accepted the address while {@code host} was public. The mask of the value does not extend to the
	 * accepted address, which stays until a change accepts the addresses again.
	 */
	@Test
	void readMasksTheHostAndStillShowsTheAcceptedAddressWhenTheInvokerMarksTheHostAsProtected() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);

		changeTheInvoker(owner, PUBLIC_HOST_ITEM, PROTECTED_HOST_ITEM);

		MvcTestResult read = read(owner, key);
		assertThat(read).bodyJson().extractingPath("$.values.host").isEqualTo("****");
		assertAddresses("the read after the change of the invoker", read, MADE_ADDRESS);
	}

	/** A protected item in the host gives no address, so the acceptance leaves the connector without one. */
	@Test
	void changeValuesRemovesTheAddressOfTheProtectedHostWhenTheOwnerSendsAcceptAddresses() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);
		changeTheInvoker(owner, PUBLIC_HOST_ITEM, PROTECTED_HOST_ITEM);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.user().sessionJwt(), key, FIRST_ETAG,
				"{\"acceptAddresses\": true}");

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertAddresses("the change", change);
		MvcTestResult read = read(owner, key);
		assertAddresses("the read after the change", read);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read after the change").doesNotContain(HOST);
	}

	@Test
	void changeValuesSetsTheAddressOfTheChangedInvokerWhenTheOwnerSendsAcceptAddresses() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);
		changeTheUrlOfTheInvoker(owner, CHANGED_URL);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.user().sessionJwt(), key, FIRST_ETAG,
				"{\"acceptAddresses\": true}");

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertAddresses("the change", change, CHANGED_ADDRESS);
		assertAddresses("the read after the change", read(owner, key), CHANGED_ADDRESS);
	}

	@Test
	void changeValuesSetsTheAddressOfTheNewHostWhenTheOwnerSendsTheHostWithAcceptAddresses() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.user().sessionJwt(), key, FIRST_ETAG,
				"{\"values\": {\"host\": \"" + OTHER_HOST + "\"}, \"acceptAddresses\": true}");

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertAddresses("the change", change, OTHER_HOST_ADDRESS);
		MvcTestResult read = read(owner, key);
		assertAddresses("the read after the change", read, OTHER_HOST_ADDRESS);
		assertThat(read).bodyJson().extractingPath("$.values.host").isEqualTo(OTHER_HOST);
	}

	/** The new host is a new address, which the change does not accept without {@code acceptAddresses}. */
	@Test
	void changeValuesKeepsTheAcceptedAddressWhenTheOwnerChangesTheHostWithoutAcceptAddresses() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.user().sessionJwt(), key, FIRST_ETAG,
				"{\"values\": {\"host\": \"" + OTHER_HOST + "\"}}");

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertAddresses("the change", change, MADE_ADDRESS);
		MvcTestResult read = read(owner, key);
		assertAddresses("the read after the change", read, MADE_ADDRESS);
		assertThat(read).bodyJson().extractingPath("$.values.host").isEqualTo(OTHER_HOST);
	}

	@Test
	void changeValuesKeepsTheAcceptedAddressWhenTheOwnerChangesAnotherValueAfterAnInvokerChange() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);
		changeTheUrlOfTheInvoker(owner, CHANGED_URL);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.user().sessionJwt(), key, FIRST_ETAG,
				"{\"values\": {\"team\": \"red\"}}");

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertAddresses("the change", change, MADE_ADDRESS);
		assertAddresses("the read after the change", read(owner, key), MADE_ADDRESS);
	}

	/** Only {@code true} accepts the addresses: {@code false} and {@code null} keep the stored ones. */
	@ParameterizedTest(name = "acceptAddresses {0}")
	@ValueSource(strings = { "false", "null" })
	void changeValuesKeepsTheAcceptedAddressWhenTheOwnerSendsAcceptAddressesThatIsNotTrue(String acceptAddresses) {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);
		changeTheUrlOfTheInvoker(owner, CHANGED_URL);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.user().sessionJwt(), key, FIRST_ETAG,
				"{\"acceptAddresses\": " + acceptAddresses + "}");

		assertThat(change).as("the change of the owner").hasStatusOk();
		assertAddresses("the change", change, MADE_ADDRESS);
		assertAddresses("the read after the change", read(owner, key), MADE_ADDRESS);
	}

	/** The tenant admin is not the owner, and the acceptance gives the new address of the changed invoker. */
	@Test
	void changeValuesGivesInvalidConnectorWithKeptCredentialAndKeepsNothingWhenTheTenantAdminSendsAcceptAddressesWithoutTheKeptCredential()
			throws JSONException {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);
		changeTheUrlOfTheInvoker(owner, CHANGED_URL);
		MvcTestResult before = read(owner, key);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, "{\"acceptAddresses\": true}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CODE);
		assertThat(JsonPath.<List<Map<String, String>>>read(LoginRequests.bodyOf(change), "$.errors"))
			.as("the errors of the refused change")
			.containsExactly(Map.of("item", "apiKey", "problem", "kept-credential"));
		MvcTestResult after = read(owner, key);
		assertThat(after.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag after the refused change")
			.containsExactly(FIRST_ETAG);
		JSONAssert.assertEquals(LoginRequests.bodyOf(before), LoginRequests.bodyOf(after), JSONCompareMode.STRICT);
		assertAddresses("the read after the refused change", after, MADE_ADDRESS);
	}

	/** The invoker and the values do not change, so the acceptance gives no new accepted address. */
	@Test
	void changeValuesKeepsTheAcceptedAddressWithoutTheKeptCredentialWhenTheTenantAdminSendsAcceptAddressesThatGiveNoNewAddress() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, "{\"acceptAddresses\": true}");

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertAddresses("the change", change, MADE_ADDRESS);
		assertAddresses("the read after the change", read(owner, key), MADE_ADDRESS);
	}

	@Test
	void changeValuesSetsTheAddressOfTheChangedInvokerWhenTheTenantAdminSendsAcceptAddressesWithTheKeptCredential() {
		Owner owner = anOwnerWithTheStatusInvoker();
		String key = make(owner);
		changeTheUrlOfTheInvoker(owner, CHANGED_URL);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, "{\"values\": {\"apiKey\": \"" + secretValue() + "\"}, \"acceptAddresses\": true}");

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertAddresses("the change", change, CHANGED_ADDRESS);
		assertAddresses("the read after the change", read(owner, key), CHANGED_ADDRESS);
	}

	/**
	 * The field {@code addresses} of the response holds exactly these addresses, each 1 time, in any order.
	 *
	 * @param description the response, for the message of a failure
	 */
	private static void assertAddresses(String description, MvcTestResult response, String... addresses) {
		assertThat(response).as(description).bodyJson().extractingPath("$.addresses").asArray()
			.as("the addresses of %s", description)
			.containsExactlyInAnyOrder((Object[]) addresses);
	}

	/** The read of the connector by its owner, which must succeed with 1 header {@code ETag}. */
	private MvcTestResult read(Owner owner, String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.user().sessionJwt(), key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the read").hasSize(1);
		return read;
	}

	/** A new OpenCelium user, logged in, and the invoker key of its upload of {@link #STATUS_DESK}. */
	private Owner anOwnerWithTheStatusInvoker() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		return new Owner(user, InvokerChanges.upload(mvc, user, STATUS_FILE_NAME, STATUS_DESK));
	}

	/** Makes the connector {@code Status Prod} of the owner with {@code host} {@value #HOST}, and gives its key. */
	private String make(Owner owner) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.user().sessionJwt(), ConnectorRequests
			.body("Status Prod", owner.invokerKey(), Map.of("host", HOST, "apiKey", secretValue())).toString()));
	}

	/** Replaces the invoker of the owner with an upload with {@code replace=true} whose operation has the URL. */
	private void changeTheUrlOfTheInvoker(Owner owner, String url) {
		changeTheInvoker(owner, STATUS_URL, url);
	}

	/**
	 * Replaces the invoker of the owner with an upload with {@code replace=true} of {@link #STATUS_DESK} that has the
	 * new part in place of the old part, which the file must have exactly 1 time.
	 */
	private void changeTheInvoker(Owner owner, String oldPart, String newPart) {
		assertThat(STATUS_DESK.split(Pattern.quote(oldPart), -1)).as("the parts around %s", oldPart).hasSize(2);
		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.user().sessionJwt(),
				InvokerRequests.xmlFile(STATUS_FILE_NAME, STATUS_DESK.replace(oldPart, newPart)));
		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload")
			.containsExactly(owner.invokerKey());
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(replace), "$[0].result")).as("the result of the upload")
			.isEqualTo("replaced");
	}

	/**
	 * An invoker with the operation of {@link #STATUS_DESK} and, for each number, 1 operation
	 * {@code getBulkStatus<n>} on the host {@code bulk-<n>.example.com}, whose path names the public item
	 * {@code team} that number of times. A text of {@value #BULK_TEAM_LENGTH} characters gives 250,000 characters for
	 * each placeholder.
	 */
	private static String bulkDesk(int... copies) {
		StringBuilder operations = new StringBuilder();
		for (int n = 1; n <= copies.length; n++) {
			operations.append("""
					    <operation id="getBulkStatus%d" name="Get the bulk status %d">
					      <request method="GET" url="https://bulk-%d.example.com/%s"/>
					      <responses>
					        <response status="200"/>
					      </responses>
					    </operation>
					""".formatted(n, n, n, "{team}".repeat(copies[n - 1])));
		}
		return """
				<invoker formatVersion="1">
				  <name>Bulk Desk</name>
				  <config>
				    <item name="host" access="public" required="true"/>
				    <item name="team" access="public"/>
				    <item name="apiKey" access="protected" required="true"/>
				  </config>
				  <operations test="getStatus">
				    <operation id="getStatus" name="Get the status">
				      <request method="GET" url="http://{host}/status">
				        <headers>
				          <header name="X-Api-Key">{apiKey}</header>
				        </headers>
				      </request>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				%s  </operations>
				</invoker>
				""".formatted(operations);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/**
	 * An OpenCelium user with its invoker.
	 *
	 * @param user       the logged-in OpenCelium user, the owner of the invoker and of its connectors
	 * @param invokerKey the invoker key of its upload of {@link #STATUS_DESK}
	 */
	private record Owner(LoggedInUser user, String invokerKey) {

	}

}
