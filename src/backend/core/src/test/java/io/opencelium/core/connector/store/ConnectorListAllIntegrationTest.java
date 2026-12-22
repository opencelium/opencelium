package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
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
 * The rule "tenant admin" gives an OpenCelium user with the role {@code ADMIN} of a self-host installation the access
 * level {@code admin} on each connector of the tenant. The default admin of the setup has the role {@code ADMIN}. The
 * other OpenCelium users of the tests have the role {@code MEMBER}.
 * <p>
 * The list {@code GET /api/connectors?all=true} gives the tenant admin each connector of the tenant, of each owner and
 * also without an ACL entry, each entry with exactly the fields of a list entry: the username of its owner in
 * {@code owner}, {@code admin} in {@code access}, and {@code not-tested} in {@code test} for a connector without a
 * test. The entry of a connector whose owner does not exist any more has {@code null} in {@code owner}. Another
 * OpenCelium user gets the status code 403 with {@code access-denied}, also with its own connectors and
 * with an ACL entry {@code admin} on a connector of another owner. Without {@code all=true}, the list of the tenant
 * admin has its own connectors and the connectors that are shared with it, each with {@code admin}, also a connector
 * with an ACL entry {@code view} for it.
 * <p>
 * A test gives each ACL entry through the share endpoint of the connector. Each test starts without a connector and
 * without an invoker, because the default admin is the same OpenCelium user in each test of the class: the list with
 * {@code all=true} gives each connector of the tenant, and the tenant admin uploads the same invoker file in more than
 * 1 test.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorListAllIntegrationTest {

	private static final String CONNECTORS = "connectors";

	private static final String INVOKERS = "invokers";

	/** The username of the default admin, the tenant admin of the tests. */
	private static final String ADMIN_USERNAME = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String VIEW = "view";

	private static final String EXECUTE = "execute";

	private static final String ADMIN = "admin";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorListAllIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachConnectorAndEachInvoker() {
		mongo.getCollection(CONNECTORS).deleteMany(new Document());
		mongo.getCollection(INVOKERS).deleteMany(new Document());
	}

	/**
	 * The tenant has an own connector of the tenant admin, a connector of another owner without an ACL entry, a
	 * connector of a third owner with an ACL entry {@code view} for the tenant admin, and a connector of that third
	 * owner with an ACL entry {@code execute} for all OpenCelium users. The list has the order of each connector list,
	 * by connector name, so the connector names give the order {@code Admin Desk}, {@code Desk Lab}, {@code Desk Prod},
	 * {@code Desk Test}, which is not the order of the makes.
	 */
	@Test
	void listWithAllTrueGivesEachConnectorOfTheTenantWithAdminInAccessWhenTheTenantAdminAsks()
			throws JSONException {
		Owner admin = theTenantAdmin();
		Owner owner = anOwner();
		Owner otherOwner = anOwner();
		Listed own = make(admin, "Admin Desk");
		Listed unshared = make(owner, "Desk Prod");
		Listed sharedWithTheAdmin = make(otherOwner, "Desk Lab");
		share(otherOwner, sharedWithTheAdmin.key(), InvokerRequests.shareBody(ADMIN_USERNAME, VIEW));
		Listed sharedWithEachUser = make(otherOwner, "Desk Test");
		share(otherOwner, sharedWithEachUser.key(), InvokerRequests.shareWithEveryoneBody(EXECUTE));

		MvcTestResult list = ConnectorRequests.listWithQuery(mvc, admin.sessionJwt(), ConnectorRequests.ALL_QUERY);

		assertEntries("the list with all=true of the tenant admin", list, own, sharedWithTheAdmin, unshared,
				sharedWithEachUser);
	}

	/** The connector {@code Desk Lab} has an owner that no OpenCelium user has; the owner of {@code Desk Prod} exists. */
	@Test
	void listWithAllTrueGivesNullInOwnerOfTheConnectorWhenItsOwnerDoesNotExistAnyMore() throws JSONException {
		Owner admin = theTenantAdmin();
		Listed withAMissingOwner = make(anOwner(), "Desk Lab");
		Listed prod = make(anOwner(), "Desk Prod");
		StoredConnectors.setMissingOwner(mongo, withAMissingOwner.key());

		MvcTestResult list = ConnectorRequests.listWithQuery(mvc, admin.sessionJwt(), ConnectorRequests.ALL_QUERY);

		assertEntries("the list with all=true of the tenant admin", list, withAMissingOwner.withoutOwner(), prod);
	}

	/**
	 * The OpenCelium user owns a connector and has an ACL entry {@code admin} on a connector of another owner, so the
	 * user has the access level {@code admin} on each connector that it can see, but does not pass the rule "tenant
	 * admin".
	 */
	@Test
	void listWithAllTrueGivesAccessDeniedWhenAnOpenCeliumUserWithoutTheRoleAdminAsks() {
		Owner user = anOwner();
		Owner owner = anOwner();
		make(user, "Desk Prod");
		Listed shared = make(owner, "Desk Lab");
		share(owner, shared.key(), InvokerRequests.shareBody(user.username(), ADMIN));

		MvcTestResult list = ConnectorRequests.listWithQuery(mvc, user.sessionJwt(), ConnectorRequests.ALL_QUERY);

		LoginRequests.assertProblem(list, HttpStatus.FORBIDDEN, "access-denied");
	}

	/**
	 * The tenant has an own connector of the tenant admin, a connector of another owner with an ACL entry {@code view}
	 * for the tenant admin, a connector of a third owner with an ACL entry {@code view} for all OpenCelium users, and a
	 * connector of that third owner without an ACL entry. The connector names give the order {@code Admin Desk},
	 * {@code Desk Lab}, {@code Desk Test}.
	 */
	@Test
	void listGivesAdminInAccessOfEachOwnAndSharedConnectorWhenTheTenantAdminListsWithoutAllTrue()
			throws JSONException {
		Owner admin = theTenantAdmin();
		Owner owner = anOwner();
		Owner otherOwner = anOwner();
		Listed own = make(admin, "Admin Desk");
		Listed sharedWithTheAdmin = make(owner, "Desk Lab");
		share(owner, sharedWithTheAdmin.key(), InvokerRequests.shareBody(ADMIN_USERNAME, VIEW));
		Listed sharedWithEachUser = make(otherOwner, "Desk Test");
		share(otherOwner, sharedWithEachUser.key(), InvokerRequests.shareWithEveryoneBody(VIEW));
		make(otherOwner, "Desk Prod");

		MvcTestResult list = ConnectorRequests.list(mvc, admin.sessionJwt());

		assertEntries("the list without all=true of the tenant admin", list, own, sharedWithTheAdmin,
				sharedWithEachUser);
	}

	/**
	 * Asserts that the list has the status code 200, the media type {@code application/json} and exactly the entries
	 * in their order, each with exactly the fields of a list entry and {@code admin} in {@code access}.
	 */
	private static void assertEntries(String description, MvcTestResult list, Listed... entries)
			throws JSONException {
		assertThat(list).as(description).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		ArrayNode expected = JSON.createArrayNode();
		for (Listed entry : entries) {
			ObjectNode item = expected.addObject();
			item.put("key", entry.key());
			item.put("name", entry.name());
			item.putNull("description");
			item.put("invoker", entry.invoker());
			item.put("owner", entry.owner());
			item.put("access", ADMIN);
			ObjectNode test = item.putObject("test");
			test.put("status", "not-tested");
			test.putNull("testedAt");
			test.putNull("reason");
			test.putNull("statusCode");
			test.putNull("step");
			test.putNull("message");
		}
		JSONAssert.assertEquals(description, expected.toString(), LoginRequests.bodyOf(list),
				JSONCompareMode.STRICT);
	}

	/**
	 * Makes a connector of the owner with the connector name, the invoker of the owner and only the necessary values,
	 * and gives the fields of its expected list entry; the connector has no description.
	 */
	private Listed make(Owner owner, String name) {
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
		return new Listed(key, name, owner.invokerKey(), owner.username());
	}

	/** A change of 1 ACL entry of the connector by its owner, through the share endpoint, which must succeed. */
	private void share(Owner owner, String key, String body) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), key, body)).as("the share %s", body)
			.hasStatusOk();
	}

	/**
	 * A new OpenCelium user with the role {@code MEMBER}, logged in, with the username that the database holds and its
	 * invoker.
	 */
	private Owner anOwner() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return new Owner(user.sessionJwt(), stored.username(), uploadTheConnectorInvoker(user.sessionJwt()));
	}

	/** The default admin of the setup, logged in, with its connector invoker. */
	private Owner theTenantAdmin() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		return new Owner(sessionJwt, ADMIN_USERNAME, uploadTheConnectorInvoker(sessionJwt));
	}

	/** Uploads {@link InvokerFiles#connectorExample()} for the OpenCelium user and gives its invoker key. */
	private String uploadTheConnectorInvoker(String sessionJwt) {
		List<String> keys = InvokerRequests.keysOf(InvokerRequests.upload(mvc, sessionJwt,
				InvokerRequests.xmlFile("connector-desk.xml", InvokerFiles.connectorExample())));
		assertThat(keys).as("the invoker keys of the upload").hasSize(1);
		return keys.get(0);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/**
	 * An OpenCelium user who makes connectors.
	 *
	 * @param sessionJwt the session JWT of its login
	 * @param username   its username
	 * @param invokerKey the invoker key of its upload of {@link InvokerFiles#connectorExample()}
	 */
	private record Owner(String sessionJwt, String username, String invokerKey) {

		@Override
		public String toString() {
			return "Owner[username=" + username + ", invokerKey=" + invokerKey + "]";
		}

	}

	/**
	 * The fields of the expected list entry of 1 connector without a description.
	 *
	 * @param key     the connector key
	 * @param name    the connector name
	 * @param invoker the invoker key
	 * @param owner   the username of the owner, or {@code null} when the owner does not exist any more
	 */
	private record Listed(String key, String name, String invoker, String owner) {

		/** The same entry for a connector whose owner does not exist any more. */
		Listed withoutOwner() {
			return new Listed(key, name, invoker, null);
		}

	}

}
