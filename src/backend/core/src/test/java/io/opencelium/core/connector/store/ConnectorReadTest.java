package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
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
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user reads 1 connector with {@code GET /api/connectors/{key}}. The owner and the tenant admin get the
 * status code 200 and the read form: the connector key, the connector name, the description or {@code null}, the
 * invoker key, the time limit, the TLS certificate check, the username of the owner, each stored value of a public or
 * a protected item of the invoker by item name, the name of each required item of the invoker without a value in
 * {@code missing}, the accepted addresses of the connector in {@code addresses}, each as {@code scheme://host:port},
 * the result of the last connector test in {@code test}: {@code not-tested} with {@code null} in the other 5 fields
 * for a connector without a test, and the connector session in {@code session}: the status {@code none} with
 * {@code null} as {@code expiresAt} for a connector without a kept value. The value is {@code ****} when the secret
 * storage holds it or when the invoker marks its item as protected, and {@code values} holds no protected value. The
 * header {@code ETag} gives the revision number of the connector as a strong entity tag. The field {@code owner} is
 * {@code null} when the owner does not exist any more.
 * <p>
 * The read follows the items that the invoker has at the time of the read, also when the owner of the connector no
 * longer has an access level on the invoker. Without an ACL entry, each other OpenCelium user gets the status code 404
 * and {@code connector-not-found}, the same response as for a connector key that no connector has, also with an access
 * level on the invoker of the connector. The default admin of the setup has the role {@code ADMIN} and is the tenant
 * admin; the other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorReadTest {

	private static final String CONNECTORS = "connectors";

	private static final String NOT_FOUND_CODE = "connector-not-found";

	/** The value of the item {@code url} in the makes of the tests: not the default of the invoker. */
	private static final String DESK_URL = "https://desk.example.org";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorReadTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/**
	 * The make gives a value to the public items {@code url} and {@code team} and to the protected items
	 * {@code apiKey} and {@code $secret}; {@code label} and {@code api.version} have the defaults of the invoker.
	 */
	@Test
	void readGivesEachFieldOfTheReadFormTheMaskOfEachProtectedItemAndTheEtagWhenTheOwnerReads()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		String secret = secretValue();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(),
				Map.of("url", DESK_URL, "apiKey", apiKey, "team", "blue", "$secret", secret));
		body.put("description", "The desk of the production.");
		body.put("timeoutSeconds", 45);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Prod",
				  "description": "The desk of the production.",
				  "invoker": "%s",
				  "timeoutSeconds": 45,
				  "tlsCertificateCheck": true,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.org",
				    "apiKey": "****",
				    "team": "blue",
				    "label": "Desk {eu:1}",
				    "api.version": "v2",
				    "$secret": "****"
				  },
				  "missing": [],
				  "addresses": ["https://desk.example.org:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(key, owner.invokerKey(), owner.username()), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(apiKey)
			.doesNotContain(secret);
	}

	/** Each field of {@code session} is in the body, also {@code expiresAt} without a value. */
	@Test
	void readGivesTheSessionNoneWithExpiresAtNullWhenTheConnectorWasNeverTested() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, owner.invokerKey(), Map.of("apiKey", secretValue()));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		Object session = JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS))
			.parse(LoginRequests.bodyOf(read))
			.read("$.session");
		assertThat(session).as("the field session of the read").isInstanceOf(Map.class);
		@SuppressWarnings("unchecked")
		Map<String, Object> fields = (Map<String, Object>) session;
		assertThat(fields).as("the field session of the read")
			.containsOnlyKeys("status", "expiresAt")
			.containsEntry("status", "none")
			.containsEntry("expiresAt", null);
	}

	/**
	 * A make gives the revision number 1, and no endpoint changes a connector yet, so the test sets another revision
	 * number in the stored connector.
	 */
	@Test
	void readGivesTheStoredRevisionNumberInTheEtagWhenTheConnectorHasAnotherRevisionNumber() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, owner.invokerKey(), Map.of("apiKey", secretValue()));
		long changed = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key), new Document("$set", new Document("revision", 4L)))
			.getModifiedCount();
		assertThat(changed).as("the stored connectors with the new revision number").isEqualTo(1L);

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"4\"");
	}

	/** The body has only the necessary fields and {@code tlsCertificateCheck} set to {@code false}. */
	@Test
	void readGivesTheTlsCertificateCheckAsFalseWhenTheMakeTurnsItOff() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode body = ConnectorRequests.body("Desk Lab", owner.invokerKey(), Map.of("apiKey", secretValue()));
		body.put("tlsCertificateCheck", false);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Lab",
				  "description": null,
				  "invoker": "%s",
				  "timeoutSeconds": 30,
				  "tlsCertificateCheck": false,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.com",
				    "apiKey": "****",
				    "label": "Desk {eu:1}",
				    "api.version": "v2"
				  },
				  "missing": [],
				  "addresses": ["https://desk.example.com:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(key, owner.invokerKey(), owner.username()), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	/**
	 * After the make, the owner changes the invoker: {@code team} becomes protected, {@code $secret} becomes public,
	 * {@code api.version} is removed, and the new item {@code region} is public and required. The connector keeps its
	 * stored values and its revision number.
	 */
	@Test
	void readShowsTheValuesAndTheMissingItemsOfTheCurrentInvokerWhenTheInvokerChangesAfterTheMake()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String team = "Team-" + UUID.randomUUID();
		String key = make(owner, owner.invokerKey(),
				Map.of("url", DESK_URL, "apiKey", secretValue(), "team", team, "$secret", secretValue()));
		changeTheItemsOfTheInvoker(owner.user(), owner.invokerKey(), config -> {
			itemOf(config, "team").put("access", "protected");
			itemOf(config, "$secret").put("access", "public");
			config.remove(indexOf(config, "api.version"));
			config.addObject().put("name", "region").put("access", "public").put("required", true);
		});

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Prod",
				  "description": null,
				  "invoker": "%s",
				  "timeoutSeconds": 30,
				  "tlsCertificateCheck": true,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.org",
				    "apiKey": "****",
				    "team": "****",
				    "label": "Desk {eu:1}",
				    "$secret": "****"
				  },
				  "missing": ["region"],
				  "addresses": ["https://desk.example.org:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(key, owner.invokerKey(), owner.username()), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(team);
	}

	/**
	 * The owner of the connector made it with the invoker of another OpenCelium user, shared at {@code view}. Then the
	 * owner of the invoker adds the required item {@code region} and removes the share. The read of the connector still
	 * gets the items of the invoker.
	 */
	@Test
	void readShowsTheValuesAndTheMissingItemsWhenTheOwnerOfTheConnectorHasNoAccessLevelOnTheInvoker()
			throws JSONException {
		Owner invokerOwner = anOwnerWithTheConnectorInvoker();
		Owner owner = anOwnerWithTheConnectorInvoker();
		share(invokerOwner, owner.username(), "view");
		String key = make(owner, invokerOwner.invokerKey(), Map.of("apiKey", secretValue(), "team", "blue"));
		changeTheItemsOfTheInvoker(invokerOwner.user(), invokerOwner.invokerKey(),
				config -> config.addObject().put("name", "region").put("access", "public").put("required", true));
		share(invokerOwner, owner.username(), "none");
		LoginRequests.assertProblem(InvokerRequests.read(mvc, owner.sessionJwt(), invokerOwner.invokerKey()),
				HttpStatus.NOT_FOUND, "invoker-not-found");

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Prod",
				  "description": null,
				  "invoker": "%s",
				  "timeoutSeconds": 30,
				  "tlsCertificateCheck": true,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.com",
				    "apiKey": "****",
				    "team": "blue",
				    "label": "Desk {eu:1}",
				    "api.version": "v2"
				  },
				  "missing": ["region"],
				  "addresses": ["https://desk.example.com:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(key, invokerOwner.invokerKey(), owner.username()), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	@Test
	void readGivesConnectorNotFoundWhenNoConnectorHasTheKey() {
		LoggedInUser reader = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult read = ConnectorRequests.read(mvc, reader.sessionJwt(), unknownKey());

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
	}

	/**
	 * The test compares the read of the connector of another owner with a read of the same connector key after the
	 * connector is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheConnectorBelongsToAnotherOwner() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = make(owner, owner.invokerKey(), Map.of("apiKey", secretValue()));

		MvcTestResult readOfAnother = ConnectorRequests.read(mvc, other.sessionJwt(), key);

		long removed = mongo.getCollection(CONNECTORS).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed connector").isEqualTo(1L);
		MvcTestResult readOfUnknown = ConnectorRequests.read(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(readOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(readOfAnother).as("the read of the connector of another owner").hasStatus(HttpStatus.NOT_FOUND);
		assertThat(readOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(readOfUnknown.getResponse().getContentType());
		assertThat(readOfAnother.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertThat(LoginRequests.bodyOf(readOfAnother)).as("the body").isEqualTo(LoginRequests.bodyOf(readOfUnknown));
	}

	/** An access level on the invoker gives no access level on a connector of that invoker. */
	@Test
	void readGivesConnectorNotFoundWhenTheReaderHasAnAccessLevelOnTheInvokerButNotOnTheConnector() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner reader = anOwnerWithTheConnectorInvoker();
		share(owner, reader.username(), "view");
		String key = make(owner, owner.invokerKey(), Map.of("apiKey", secretValue()));

		MvcTestResult read = ConnectorRequests.read(mvc, reader.sessionJwt(), key);

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
	}

	@Test
	void readGivesTheReadFormWithTheUsernameOfTheOwnerWhenTheTenantAdminReadsAConnectorOfAnotherOwner()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		String key = make(owner, owner.invokerKey(), Map.of("apiKey", apiKey, "team", "blue"));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult read = ConnectorRequests.read(mvc, admin, key);

		assertThat(read).as("the read of the tenant admin").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Prod",
				  "description": null,
				  "invoker": "%s",
				  "timeoutSeconds": 30,
				  "tlsCertificateCheck": true,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.com",
				    "apiKey": "****",
				    "team": "blue",
				    "label": "Desk {eu:1}",
				    "api.version": "v2"
				  },
				  "missing": [],
				  "addresses": ["https://desk.example.com:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(key, owner.invokerKey(), owner.username()), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(apiKey);
	}

	@Test
	void readGivesNullInOwnerAndEachOtherFieldWhenTheOwnerDoesNotExistAnyMore() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, owner.invokerKey(), Map.of("apiKey", secretValue()));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		ObjectNode expected = InvokerChanges.jsonOf(LoginRequests.bodyOf(ConnectorRequests.read(mvc, admin, key)));
		expected.putNull("owner");
		StoredConnectors.setMissingOwner(mongo, key);

		MvcTestResult read = ConnectorRequests.read(mvc, admin, key);

		assertThat(read).as("the read of the tenant admin").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals(expected.toString(), LoginRequests.bodyOf(read), JSONCompareMode.STRICT);
	}

	/**
	 * A new OpenCelium user, logged in, with the username that core gives in the field {@code owner}, and the invoker
	 * key of its upload of {@link InvokerFiles#connectorExample()}.
	 */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return new Owner(user, stored.username(), invokerKey);
	}

	/** Makes the connector {@code Desk Prod} of the owner with the invoker and the values, and gives its key. */
	private String make(Owner owner, String invokerKey, Map<String, String> values) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invokerKey, values).toString()));
	}

	/** Sets the access level of the OpenCelium user on the invoker of the owner; {@code none} removes the share. */
	private void share(Owner invokerOwner, String username, String level) {
		assertThat(InvokerRequests.share(mvc, invokerOwner.sessionJwt(), invokerOwner.invokerKey(),
				InvokerRequests.shareBody(username, level)))
			.as("the share of the invoker at %s", level)
			.hasStatusOk();
	}

	/** Changes the full invoker with the header {@code If-Match} of a read, with the change of its config items. */
	private void changeTheItemsOfTheInvoker(LoggedInUser invokerOwner, String invokerKey, Consumer<ArrayNode> change) {
		InvokerChanges.Read invoker = InvokerChanges.read(mvc, invokerOwner, invokerKey);
		ObjectNode jsonForm = InvokerChanges.jsonOf(invoker.body());
		change.accept((ArrayNode) jsonForm.get("config"));
		assertThat(InvokerRequests.change(mvc, invokerOwner.sessionJwt(), invokerKey, invoker.etag(),
				jsonForm.toString()))
			.as("the change of the invoker")
			.hasStatusOk();
	}

	private static ObjectNode itemOf(ArrayNode config, String name) {
		return (ObjectNode) config.get(indexOf(config, name));
	}

	/** The position of the item in the config of the JSON form of an invoker, which must have the item. */
	private static int indexOf(ArrayNode config, String name) {
		for (int index = 0; index < config.size(); index++) {
			if (name.equals(config.get(index).path("name").asString())) {
				return index;
			}
		}
		throw new AssertionError("The config of the invoker has no item " + name + ".");
	}

	/** A connector key of the form of core that no connector has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/**
	 * An OpenCelium user who makes connectors.
	 *
	 * @param user       the stored and logged-in user
	 * @param username   its username
	 * @param invokerKey the invoker key of its invoker of the connector tests
	 */
	private record Owner(LoggedInUser user, String username, String invokerKey) {

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

}
