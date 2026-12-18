package io.opencelium.core.connector;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.bson.types.Binary;
import org.json.JSONException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner of a connector sets its proxy with the field {@code proxy} of the make and of the change of the values
 * ({@code PATCH /api/connectors/{key}/values}), and the read, the make and the change show it: {@code inherit} for a
 * make without the field, {@code none}, or {@code own} with the proxy URL, the proxy username and {@code ****} in place
 * of the proxy password. The proxy password is 1 secret of the tenant: no response, no document other than its
 * ciphertext and no line of the application log holds it, also not the response to a refused make or change.
 * <p>
 * A change without a proxy password keeps the kept proxy password when it has the same proxy URL. With a new proxy URL
 * and a proxy username, it must give the proxy password again, also from the owner: else the change gets 400 with
 * {@code invalid-connector}, and core keeps nothing. A change with a new proxy password replaces the secret, and a
 * change to {@code inherit} or {@code none}, a change without a proxy username and the delete of the connector delete
 * it. A change with an old revision number gets 412 with {@code revision-mismatch}, and a make with a connector name
 * that the owner has gets 409 with {@code connector-name-in-use}; neither leaves a new secret of the tenant. A change
 * of the proxy removes the result of the last test of the connector, so that the read shows {@code not-tested}.
 * <p>
 * The OpenCelium users of the tests have the role {@code MEMBER}. The invoker of the tests is
 * {@link InvokerFiles#connectorExample()}, with the protected item {@code apiKey}, required, so each connector of the
 * tests has 1 secret for its values. The tests of the result of a test use {@link InvokerFiles#statusDesk} with a
 * WireMock server on {@code 127.0.0.1} as the external system, without a proxy.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorProxyTest {

	private static final String CONNECTORS = "connectors";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String INVALID_CODE = "invalid-connector";

	private static final String URL = "http://proxy.acme.com:3128";

	private static final String NEW_URL = "http://proxy2.acme.com:3128";

	private static final String USERNAME = "oc-proxy";

	private static final String STATUS_PATH = "/status";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorProxyTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	private final String password = newPassword();

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@Test
	void makeGivesProxyInheritWhenTheBodyHasNoProxy() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();

		MvcTestResult make = make(owner, null);

		String key = ConnectorRequests.keyOf(make);
		assertProxy("the make", make, "{\"mode\": \"inherit\"}");
		assertProxy("the read", read(owner, key).result(), "{\"mode\": \"inherit\"}");
	}

	@Test
	void makeGivesTheProxyUrlTheProxyUsernameAndTheMaskWhenTheBodyHasAnOwnProxyWithAProxyPassword(
			CapturedOutput output) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();

		MvcTestResult make = make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password));

		String key = ConnectorRequests.keyOf(make);
		assertProxy("the make", make, ownWithMask(URL, USERNAME));
		MvcTestResult read = read(owner, key).result();
		assertProxy("the read", read, ownWithMask(URL, USERNAME));
		assertThat(LoginRequests.bodyOf(make)).as("the body of the make").doesNotContain(password);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(password);
		assertThat(output.getAll()).as("the log").doesNotContain(password);
	}

	@Test
	void makeKeepsTheProxyPasswordOnlyInTheSecretStorageOfTheTenantWhenTheBodyHasAnOwnProxyWithAProxyPassword() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBefore = secretIds();

		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));

		String proxySecret = proxySecretIdOf(key, secretsBefore);
		assertThat(readSecret(proxySecret)).as("the secret of the proxy password").isEqualTo(password);
		for (String collection : mongo.getCollectionNames()) {
			for (Document document : mongo.getCollection(collection).find()) {
				assertNoPlaintext(document, collection, password);
			}
		}
	}

	@Test
	void changeValuesGivesTheProxyUrlTheProxyUsernameAndTheMaskWhenTheOwnerSetsAnOwnProxy(CapturedOutput output)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = ConnectorRequests.keyOf(make(owner, null));
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", URL, USERNAME, password)));

		assertThat(change).as("the change of the proxy").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertProxy("the change", change, ownWithMask(URL, USERNAME));
		MvcTestResult read = read(owner, key).result();
		assertProxy("the read", read, ownWithMask(URL, USERNAME));
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(password);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(password);
		assertThat(output.getAll()).as("the log").doesNotContain(password);
		Set<String> added = minus(secretIds(), secretsBefore);
		assertThat(added).as("the new secrets of the tenant").hasSize(1);
		assertThat(readSecret(added.iterator().next())).as("the secret of the proxy password").isEqualTo(password);
		assertNoPlaintext(storedConnector(key), CONNECTORS, password);
	}

	@Test
	void changeValuesGivesInvalidConnectorAndKeepsTheProxyWhenTheOwnerGivesANewProxyUrlWithoutTheKeptProxyPassword()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String proxySecret = proxySecretIdOf(key, secretsBeforeTheMake);
		Read before = read(owner, key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", NEW_URL, USERNAME, null)));

		assertErrors(change, "[{\"field\": \"proxy.password\", \"problem\": \"missing-field\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
		assertThat(readSecret(proxySecret)).as("the secret of the proxy password").isEqualTo(password);
	}

	@Test
	void changeValuesKeepsTheProxyPasswordWhenTheOwnerGivesTheSameProxyUrlWithoutIt() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String proxySecret = proxySecretIdOf(key, secretsBeforeTheMake);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", URL, USERNAME, null)));

		assertThat(change).as("the change with the same proxy URL").hasStatusOk();
		assertProxy("the change", change, ownWithMask(URL, USERNAME));
		assertProxy("the read", read(owner, key).result(), ownWithMask(URL, USERNAME));
		assertThat(secretIds()).as("the secrets of the tenant after the change").isEqualTo(secretsBefore);
		assertThat(readSecret(proxySecret)).as("the secret of the proxy password").isEqualTo(password);
	}

	@Test
	void changeValuesReplacesTheProxyPasswordWhenTheOwnerGivesANewProxyUrlWithANewProxyPassword() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String oldSecret = proxySecretIdOf(key, secretsBeforeTheMake);
		Set<String> secretsBefore = secretIds();
		String newPassword = newPassword();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", NEW_URL, USERNAME, newPassword)));

		assertThat(change).as("the change with a new proxy URL and a new proxy password").hasStatusOk();
		assertProxy("the read", read(owner, key).result(), ownWithMask(NEW_URL, USERNAME));
		Set<String> secretsAfter = secretIds();
		assertThat(secretsAfter).as("the secrets of the tenant after the change").doesNotContain(oldSecret);
		Set<String> added = minus(secretsAfter, secretsBefore);
		assertThat(added).as("the new secrets of the tenant").hasSize(1);
		assertThat(readSecret(added.iterator().next())).as("the new secret of the proxy password")
			.isEqualTo(newPassword);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(newPassword);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "inherit", "none" })
	void changeValuesDeletesTheProxyPasswordWhenTheOwnerChangesTheProxyToInheritOrNone(String mode)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String proxySecret = proxySecretIdOf(key, secretsBeforeTheMake);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy(mode, null, null, null)));

		assertThat(change).as("the change of the proxy to %s", mode).hasStatusOk();
		assertProxy("the read", read(owner, key).result(), "{\"mode\": \"" + mode + "\"}");
		assertThat(secretIds()).as("the secrets of the tenant after the change")
			.isEqualTo(minus(secretsBefore, Set.of(proxySecret)));
	}

	@Test
	void changeValuesDeletesTheProxyPasswordWhenTheOwnerGivesAnOwnProxyWithoutAProxyUsername() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String proxySecret = proxySecretIdOf(key, secretsBeforeTheMake);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", URL, null, null)));

		assertThat(change).as("the change without a proxy username").hasStatusOk();
		assertProxy("the read", read(owner, key).result(), "{\"mode\": \"own\", \"url\": \"" + URL + "\"}");
		assertThat(secretIds()).as("the secrets of the tenant after the change")
			.isEqualTo(minus(secretsBefore, Set.of(proxySecret)));
	}

	@Test
	void deleteDeletesTheProxyPasswordWithTheConnector() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String proxySecret = proxySecretIdOf(key, secretsBeforeTheMake);

		MvcTestResult delete = ConnectorRequests.delete(mvc, owner.sessionJwt(), key);

		assertThat(delete).as("the delete of the connector").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(secretIds()).as("the secrets of the tenant after the delete").doesNotContain(proxySecret)
			.isEqualTo(secretsBeforeTheMake);
	}

	/** A change of the name makes the revision number 2, so the change of the values with the first one is stale. */
	@Test
	void changeValuesGivesRevisionMismatchAndKeepsNoNewSecretWhenTheIfMatchIsStaleAndTheChangeGivesANewProxyPassword()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBeforeTheMake = secretIds();
		String key = ConnectorRequests.keyOf(make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password)));
		String proxySecret = proxySecretIdOf(key, secretsBeforeTheMake);
		MvcTestResult rename = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{\"name\": \"Desk Test\"}");
		assertThat(rename).as("the change of the name").hasStatusOk();
		Read before = read(owner, key);
		Set<String> secretsBefore = secretIds();
		long secretCountBefore = mongo.getCollection(TENANT_SECRETS).countDocuments();
		String newPassword = newPassword();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", NEW_URL, USERNAME, newPassword)));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertThat(mongo.getCollection(TENANT_SECRETS).countDocuments())
			.as("the number of secrets of the tenant after the refused change").isEqualTo(secretCountBefore);
		assertKeptNothing(owner, key, before, secretsBefore);
		assertThat(readSecret(proxySecret)).as("the secret of the proxy password").isEqualTo(password);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(newPassword);
	}

	/**
	 * The unique index of the owner refuses the second connector name after the make wrote the secrets, so the make
	 * deletes them.
	 */
	@Test
	void makeGivesConnectorNameInUseAndKeepsNoNewSecretWhenTheBodyHasAnOwnProxyWithAProxyPasswordAndTheNameIsInUse() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ConnectorRequests.keyOf(make(owner, null));
		Set<String> secretsBefore = secretIds();
		long secretCountBefore = mongo.getCollection(TENANT_SECRETS).countDocuments();

		MvcTestResult make = make(owner, ConnectorRequests.proxy("own", URL, USERNAME, password));

		LoginRequests.assertProblem(make, HttpStatus.CONFLICT, "connector-name-in-use");
		assertThat(mongo.getCollection(TENANT_SECRETS).countDocuments())
			.as("the number of secrets of the tenant after the refused make").isEqualTo(secretCountBefore);
		assertThat(secretIds()).as("the secrets of the tenant after the refused make").isEqualTo(secretsBefore);
		assertThat(LoginRequests.bodyOf(make)).as("the body of the make").doesNotContain(password);
	}

	@Test
	void makeGivesInvalidConnectorWithoutTheProxyPasswordAndKeepsNoSecretWhenTheProxyUrlBreaksARule(
			CapturedOutput output) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = make(owner,
				ConnectorRequests.proxy("own", "https://proxy.acme.com:3128", USERNAME, password));

		assertErrors(make, "[{\"field\": \"proxy.url\", \"problem\": \"wrong-form\"}]");
		assertThat(LoginRequests.bodyOf(make)).as("the body of the make").doesNotContain(password);
		assertThat(output.getAll()).as("the log").doesNotContain(password);
		assertThat(secretIds()).as("the secrets of the tenant after the refused make").isEqualTo(secretsBefore);
	}

	@Test
	void changeValuesGivesInvalidConnectorWithoutTheProxyPasswordAndKeepsNothingWhenTheProxyUrlBreaksARule(
			CapturedOutput output) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = ConnectorRequests.keyOf(make(owner, null));
		Read before = read(owner, key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(ConnectorRequests.proxy("own", "socks5://proxy.acme.com:1080", USERNAME, password)));

		assertErrors(change, "[{\"field\": \"proxy.url\", \"problem\": \"wrong-form\"}]");
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(password);
		assertThat(output.getAll()).as("the log").doesNotContain(password);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/**
	 * The connector is tested with {@code inherit} and without a global proxy, so the test reaches the external system
	 * directly. The change gives only the field {@code proxy}.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "none", "own" })
	void readShowsNotTestedWhenTheOwnerChangesOnlyTheProxyOfATestedConnector(String mode) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}" + STATUS_PATH, true, ""));
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Status Prod", invokerKey, Map.of("url", externalSystem.url(), "apiKey", newPassword()))
			.toString()));
		externalSystem.server()
			.stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
		assertThat(ConnectorRequests.test(mvc, owner.sessionJwt(), key)).as("the test of the connector")
			.hasStatusOk();
		assertThat(testStatusOf(ConnectorRequests.read(mvc, owner.sessionJwt(), key)))
			.as("the status of the test in the read before the change").isEqualTo("ok");
		ObjectNode proxy = "own".equals(mode) ? ConnectorRequests.proxy("own", URL, USERNAME, password)
				: ConnectorRequests.proxy(mode, null, null, null);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				proxyBody(proxy));

		assertThat(change).as("the change of the proxy to %s", mode).hasStatusOk();
		assertThat(testStatusOf(ConnectorRequests.read(mvc, owner.sessionJwt(), key)))
			.as("the status of the test in the read after the change of the proxy").isEqualTo("not-tested");
	}

	/** The field {@code proxy} of the body of the response is exactly the JSON object. */
	private static void assertProxy(String description, MvcTestResult response, String expected)
			throws JSONException {
		JsonNode proxy = JSON.readTree(LoginRequests.bodyOf(response)).get("proxy");
		assertThat(proxy).as("the field proxy of %s", description).isNotNull();
		JSONAssert.assertEquals(expected, proxy.toString(), JSONCompareMode.STRICT);
	}

	/** The response is {@code invalid-connector} with exactly these errors, in this order. */
	private static void assertErrors(MvcTestResult response, String errors) throws JSONException {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, INVALID_CODE);
		JSONAssert.assertEquals(errors, JSON.readTree(LoginRequests.bodyOf(response)).get("errors").toString(),
				JSONCompareMode.STRICT);
	}

	/**
	 * The read gives the same read form and the same header {@code ETag} as the read before the refused change, and
	 * the secrets of the tenant are the same.
	 */
	private void assertKeptNothing(Owner owner, String key, Read before, Set<String> secretsBefore)
			throws JSONException {
		Read now = read(owner, key);
		assertThat(now.etag()).as("the header ETag of the read after the refused change").isEqualTo(before.etag());
		JSONAssert.assertEquals(before.body(), now.body(), JSONCompareMode.STRICT);
		assertThat(secretIds()).as("the secrets of the tenant after the refused change").isEqualTo(secretsBefore);
	}

	/** The JSON object of an own proxy with the proxy username and the mask in place of the proxy password. */
	private static String ownWithMask(String url, String username) {
		return "{\"mode\": \"own\", \"url\": \"" + url + "\", \"username\": \"" + username
				+ "\", \"password\": \"****\"}";
	}

	/** The status of the result of the last test in the body of a read, which must succeed. */
	private static String testStatusOf(MvcTestResult read) {
		assertThat(read).as("the read of the connector").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(read), "$.test.status");
	}

	/** The make of the connector {@code Desk Prod} of the owner, with a value for {@code apiKey} and the proxy. */
	private MvcTestResult make(Owner owner, ObjectNode proxy) {
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", newPassword()));
		if (proxy != null) {
			body.set("proxy", proxy);
		}
		return ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());
	}

	/** The body {@code {"proxy": {...}}} of a change of the values. */
	private static String proxyBody(ObjectNode proxy) {
		ObjectNode body = JSON.createObjectNode();
		body.set("proxy", proxy);
		return body.toString();
	}

	/** The read of the connector by the owner, which must succeed with 1 header {@code ETag}. */
	private Read read(Owner owner, String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(read, LoginRequests.bodyOf(read), etags.get(0));
	}

	/**
	 * The secret of the proxy password of a new connector: the 1 secret of the tenant that is new since the IDs before
	 * the make and that no stored value of the connector names.
	 */
	private String proxySecretIdOf(String key, Set<String> secretsBeforeTheMake) {
		Set<String> added = minus(secretIds(), secretsBeforeTheMake);
		storedConnector(key).getList("values", Document.class).forEach(value -> added.remove(value.getString(
				"secretId")));
		assertThat(added).as("the new secrets of the tenant that no stored value names").hasSize(1);
		return added.iterator().next();
	}

	/** The connector document, as the test MongoDB client reads it: the connector key is the document ID. */
	private Document storedConnector(String key) {
		Document stored = mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored connector %s", key).isNotNull();
		return stored;
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	private String readSecret(String id) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, id)));
		return new String(value, StandardCharsets.UTF_8);
	}

	/**
	 * A new OpenCelium user, logged in, with the invoker key of its upload of {@link InvokerFiles#connectorExample()}.
	 */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
		return new Owner(user, invokerKey);
	}

	/** @return the IDs without the removed ones, as a new set */
	private static Set<String> minus(Set<String> ids, Set<String> removed) {
		Set<String> result = new HashSet<>(ids);
		result.removeAll(removed);
		return result;
	}

	/** Each value of the document, also inside a subdocument, a list or as bytes, does not hold the plaintext. */
	private static void assertNoPlaintext(Object value, String place, String plaintext) {
		if (value instanceof Document document) {
			document.forEach((key, field) -> assertNoPlaintext(field, place + "." + key, plaintext));
		}
		else if (value instanceof List<?> list) {
			list.forEach(item -> assertNoPlaintext(item, place, plaintext));
		}
		else if (value instanceof String text) {
			assertThat(text).as(place).doesNotContain(plaintext);
		}
		else if (value instanceof Binary binary) {
			assertThat(Bytes.contains(binary.getData(), plaintext.getBytes(StandardCharsets.UTF_8))).as(place)
				.isFalse();
		}
	}

	/** A new random value, so that the plaintext of each case is unique and fixed nowhere in the code. */
	private static String newPassword() {
		return "Proxy-" + UUID.randomUUID();
	}

	/**
	 * A read of a connector.
	 *
	 * @param result the response
	 * @param body   the read form
	 * @param etag   the value of the header {@code ETag}, for example {@code "1"} with the quotes
	 */
	private record Read(MvcTestResult result, String body, String etag) {

	}

	/**
	 * An OpenCelium user who makes connectors.
	 *
	 * @param user       the stored and logged-in user
	 * @param invokerKey the invoker key of its upload of the invoker of the tests
	 */
	private record Owner(LoggedInUser user, String invokerKey) {

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

}
