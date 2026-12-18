package io.opencelium.core.connector;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user who is not the owner of a connector, with an ACL entry {@code edit} on it or as the tenant admin,
 * changes its proxy with the field {@code proxy} of the change of the values. A change that sends the requests of the
 * connector through another proxy must give each kept credential again: a change to {@code own} or to {@code inherit}
 * from another mode, and a new proxy URL. Without them, the change gets 400 with {@code invalid-connector} and the
 * problem code {@code kept-credential} for each kept credential, and core keeps nothing: the read and the secrets of
 * the tenant stay as they were. With each kept credential, core keeps the change. The proxy password is not a kept
 * credential.
 * <p>
 * The owner gives no kept credential again. A change of only the proxy username or the proxy password at the same
 * proxy URL sends the requests through the same proxy, and a change to {@code none} sends them through no proxy, so
 * neither needs a kept credential.
 * <p>
 * The owner gives each ACL entry through the share endpoint of the connector, and the access level {@code view} on the
 * invoker through the share endpoint of the invoker. The OpenCelium users of the tests have the role {@code MEMBER};
 * the default admin of the setup is the tenant admin. The invoker of the tests is
 * {@link InvokerFiles#connectorExample()}, and each connector has the 2 kept credentials {@code apiKey}, required, and
 * {@code $secret}, in this order of the invoker.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorProxyAccessTest {

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String INVALID_CODE = "invalid-connector";

	/** The errors of a change that does not give the 2 kept credentials of a connector of the tests. */
	private static final String KEPT_CREDENTIAL_ERRORS = "[{\"item\": \"apiKey\", \"problem\": \"kept-credential\"},"
			+ " {\"item\": \"$secret\", \"problem\": \"kept-credential\"}]";

	private static final String URL = "http://proxy.acme.com:3128";

	private static final String NEW_URL = "http://proxy2.acme.com:3128";

	private static final String USERNAME = "oc-proxy";

	private static final String NEW_USERNAME = "oc-proxy-2";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorProxyAccessTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void changeValuesGivesInvalidConnectorWithKeptCredentialAndKeepsNothingWhenTheEditorSetsAnOwnProxyWithoutTheKeptCredentials(
			CapturedOutput output) throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(null);
		Read before = readOfTheOwner(shared);
		Set<String> secretsBefore = secretIds();
		String password = newSecret();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, shared.editor().sessionJwt(), shared.key(),
				FIRST_ETAG, body(ConnectorRequests.proxy("own", URL, USERNAME, password), false));

		assertErrors(change, KEPT_CREDENTIAL_ERRORS);
		assertKeptNothing(shared, before, secretsBefore);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(password);
		assertThat(output.getAll()).as("the log").doesNotContain(password);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThroughAnotherProxy")
	void changeValuesGivesInvalidConnectorWithKeptCredentialAndKeepsNothingWhenTheEditorSendsTheRequestsThroughAnotherProxyWithoutTheKeptCredentials(
			String form, ObjectNode stored, ObjectNode changed, String shown) throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(stored);
		Read before = readOfTheOwner(shared);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, shared.editor().sessionJwt(), shared.key(),
				FIRST_ETAG, body(changed, false));

		assertErrors(change, KEPT_CREDENTIAL_ERRORS);
		assertKeptNothing(shared, before, secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThroughAnotherProxy")
	void changeValuesGivesTheReadFormWithTheNewProxyWhenTheEditorSendsTheRequestsThroughAnotherProxyAndGivesEachKeptCredential(
			String form, ObjectNode stored, ObjectNode changed, String shown) throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(stored);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, shared.editor().sessionJwt(), shared.key(),
				FIRST_ETAG, body(changed, true));

		assertThat(change).as("the change of the editor with each kept credential").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertProxy("the read of the owner", readOfTheOwner(shared).body(), shown);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThroughAnotherProxy")
	void changeValuesGivesTheReadFormWithTheNewProxyWhenTheOwnerSendsTheRequestsThroughAnotherProxyWithoutTheKeptCredentials(
			String form, ObjectNode stored, ObjectNode changed, String shown) throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(stored);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, shared.owner().sessionJwt(), shared.key(),
				FIRST_ETAG, body(changed, false));

		assertThat(change).as("the change of the owner without the kept credentials").hasStatusOk();
		assertProxy("the change", LoginRequests.bodyOf(change), shown);
		assertProxy("the read of the owner", readOfTheOwner(shared).body(), shown);
	}

	/**
	 * Each case sends the requests of the connector through another proxy. The stored proxy is {@code null} for a make
	 * without the field {@code proxy}, which gives {@code inherit}. The last argument is the field {@code proxy} of a
	 * read after a change that core keeps.
	 */
	static Stream<Arguments> changesThroughAnotherProxy() {
		return Stream.of(
				arguments("inherit to own", null, ConnectorRequests.proxy("own", URL, USERNAME, newSecret()),
						ownWithMask(URL, USERNAME)),
				arguments("none to own", ConnectorRequests.proxy("none", null, null, null),
						ConnectorRequests.proxy("own", URL, null, null),
						"{\"mode\": \"own\", \"url\": \"" + URL + "\"}"),
				arguments("own to own with a new proxy URL", ConnectorRequests.proxy("own", URL, USERNAME, newSecret()),
						ConnectorRequests.proxy("own", NEW_URL, USERNAME, newSecret()), ownWithMask(NEW_URL, USERNAME)),
				arguments("own to inherit", ConnectorRequests.proxy("own", URL, USERNAME, newSecret()),
						ConnectorRequests.proxy("inherit", null, null, null), "{\"mode\": \"inherit\"}"),
				arguments("none to inherit", ConnectorRequests.proxy("none", null, null, null),
						ConnectorRequests.proxy("inherit", null, null, null), "{\"mode\": \"inherit\"}"),
				arguments("own to a JSON null, which is inherit",
						ConnectorRequests.proxy("own", URL, USERNAME, newSecret()), null, "{\"mode\": \"inherit\"}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesAtTheSameProxyUrl")
	void changeValuesGivesTheReadFormWhenTheEditorChangesOnlyTheProxyUsernameOrTheProxyPasswordAtTheSameProxyUrl(
			String form, ObjectNode changed, String shown) throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(ConnectorRequests.proxy("own", URL, USERNAME, newSecret()));

		MvcTestResult change = ConnectorRequests.changeValues(mvc, shared.editor().sessionJwt(), shared.key(),
				FIRST_ETAG, body(changed, false));

		assertThat(change).as("the change of the editor at the same proxy URL").hasStatusOk();
		assertProxy("the read of the owner", readOfTheOwner(shared).body(), shown);
	}

	static Stream<Arguments> changesAtTheSameProxyUrl() {
		return Stream.of(
				arguments("a new proxy username", ConnectorRequests.proxy("own", URL, NEW_USERNAME, null),
						ownWithMask(URL, NEW_USERNAME)),
				arguments("a new proxy password", ConnectorRequests.proxy("own", URL, USERNAME, newSecret()),
						ownWithMask(URL, USERNAME)));
	}

	/**
	 * With {@code none}, the requests of the connector go without a proxy: no new party gets them, so the change needs
	 * no kept credential.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("proxiesBeforeNone")
	void changeValuesGivesTheReadFormWithProxyNoneWhenTheEditorSetsNoneWithoutTheKeptCredentials(String form,
			ObjectNode stored) throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(stored);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, shared.editor().sessionJwt(), shared.key(),
				FIRST_ETAG, body(ConnectorRequests.proxy("none", null, null, null), false));

		assertThat(change).as("the change of the editor to none").hasStatusOk();
		assertProxy("the read of the owner", readOfTheOwner(shared).body(), "{\"mode\": \"none\"}");
	}

	static Stream<Arguments> proxiesBeforeNone() {
		return Stream.of(arguments("inherit to none", null),
				arguments("own to none", ConnectorRequests.proxy("own", URL, USERNAME, newSecret())));
	}

	/** The tenant admin has the access level admin on each connector of the tenant and is not its owner. */
	@Test
	void changeValuesGivesInvalidConnectorWithKeptCredentialAndKeepsNothingWhenTheTenantAdminSetsAnOwnProxyWithoutTheKeptCredentials()
			throws JSONException {
		Shared shared = aConnectorSharedWithAnEditor(null);
		Read before = readOfTheOwner(shared);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				shared.key(), FIRST_ETAG, body(ConnectorRequests.proxy("own", URL, null, null), false));

		assertErrors(change, KEPT_CREDENTIAL_ERRORS);
		assertKeptNothing(shared, before, secretsBefore);
	}

	/** The field {@code proxy} of the body is exactly the JSON object. */
	private static void assertProxy(String description, String body, String expected) throws JSONException {
		JsonNode proxy = JSON.readTree(body).get("proxy");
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
	 * The read of the owner gives the same read form and the same header {@code ETag} as the read before the refused
	 * change, and the secrets of the tenant are the same.
	 */
	private void assertKeptNothing(Shared shared, Read before, Set<String> secretsBefore) throws JSONException {
		Read now = readOfTheOwner(shared);
		assertThat(now.etag()).as("the header ETag of the read after the refused change").isEqualTo(before.etag());
		JSONAssert.assertEquals(before.body(), now.body(), JSONCompareMode.STRICT);
		assertThat(secretIds()).as("the secrets of the tenant after the refused change").isEqualTo(secretsBefore);
	}

	/**
	 * A connector of a new owner with a value for each of the 2 kept credentials, the value {@code blue} of the public
	 * item {@code team}, and the proxy, which the owner gives at the make. A new OpenCelium user gets the ACL entry
	 * {@code edit} on the connector and the access level {@code view} on its invoker. The connector has the revision
	 * number 1.
	 *
	 * @param proxy the field {@code proxy} of the make; {@code null} for a make without it
	 */
	private Shared aConnectorSharedWithAnEditor(ObjectNode proxy) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		ObjectNode make = ConnectorRequests.body("Desk Prod", invokerKey,
				Map.of("apiKey", newSecret(), "$secret", newSecret(), "team", "blue"));
		if (proxy != null) {
			make.set("proxy", proxy);
		}
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), make.toString()));
		LoggedInUser editor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(editor), "edit")))
			.as("the share of the connector with the level edit").hasStatusOk();
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), invokerKey,
				InvokerRequests.shareBody(usernameOf(editor), "view")))
			.as("the share of the invoker with the level view").hasStatusOk();
		return new Shared(owner, editor, key);
	}

	/**
	 * The body of a change of the values with the field {@code proxy}; a {@code null} proxy is a JSON {@code null}.
	 *
	 * @param withKeptCredentials {@code true} to give a new value for each of the 2 kept credentials too
	 */
	private static String body(ObjectNode proxy, boolean withKeptCredentials) {
		ObjectNode body = JSON.createObjectNode();
		if (proxy == null) {
			body.putNull("proxy");
		}
		else {
			body.set("proxy", proxy);
		}
		if (withKeptCredentials) {
			ObjectNode values = body.putObject("values");
			values.put("apiKey", newSecret());
			values.put("$secret", newSecret());
		}
		return body.toString();
	}

	/** The read of the connector by its owner, which must succeed with 1 header {@code ETag}. */
	private Read readOfTheOwner(Shared shared) {
		MvcTestResult read = ConnectorRequests.read(mvc, shared.owner().sessionJwt(), shared.key());
		assertThat(read).as("the read of the owner").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(LoginRequests.bodyOf(read), etags.get(0));
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	/** The username of the OpenCelium user as the database holds it, for the body of a share. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** The JSON object of an own proxy with the proxy username and the mask in place of the proxy password. */
	private static String ownWithMask(String url, String username) {
		return "{\"mode\": \"own\", \"url\": \"" + url + "\", \"username\": \"" + username
				+ "\", \"password\": \"****\"}";
	}

	/** A new random value for a credential or a proxy password, unique for each case and fixed nowhere in the code. */
	private static String newSecret() {
		return "Secret-" + UUID.randomUUID();
	}

	/**
	 * A read of a connector.
	 *
	 * @param body the read form
	 * @param etag the value of the header {@code ETag}, for example {@code "1"} with the quotes
	 */
	private record Read(String body, String etag) {

	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner  the logged-in owner of the connector and of its invoker
	 * @param editor the logged-in OpenCelium user with the ACL entry {@code edit} and {@code view} on the invoker
	 * @param key    the connector key
	 */
	private record Shared(LoggedInUser owner, LoggedInUser editor, String key) {

	}

}
