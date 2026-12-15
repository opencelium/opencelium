package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.authz.StoredAclForm.SubjectKind;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user lists the connectors with {@code GET /api/connectors}. The response has the status code 200 and
 * a JSON array without pages, with 1 entry for each connector that the OpenCelium user owns and no entry for a
 * connector of another owner without an ACL entry, also when that connector name differs only in upper case and lower
 * case. The tenant admin gets only its own connectors in the list, because the rule "tenant admin" does not apply to a
 * list. An OpenCelium user without a connector gets an empty array.
 * <p>
 * Each entry has exactly the connector key in {@code key}, the connector name in {@code name}, the description or
 * {@code null} in {@code description}, the invoker key in {@code invoker} and the username of the owner in
 * {@code owner}: no values, no missing items, no time limit and no TLS certificate check, and thus no protected value.
 * The entries are in the order of the connector names, not case-sensitive, and 2 entries with connector names that
 * differ only in upper case and lower case are in the order of the usernames of their owners.
 * <p>
 * The default admin of the setup has the role {@code ADMIN} and is the tenant admin; the other OpenCelium users of the
 * tests have no role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorListTest {

	private static final String CONNECTORS = "connectors";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorListTest.class, () -> dataDir);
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
	 * Each test starts without a connector. The default admin is the same OpenCelium user in each test of the class,
	 * and an ACL entry for each OpenCelium user puts a connector in the list of each OpenCelium user, so a connector of
	 * 1 test must not stay for the next test.
	 */
	@BeforeEach
	void removeEachConnector() {
		mongo.getCollection(CONNECTORS).deleteMany(new Document());
	}

	/**
	 * The first owner makes {@code beta} and {@code Alpha}, and the other owner makes {@code alpha}, a connector name
	 * that differs from a connector name of the first owner only in upper case and lower case.
	 */
	@Test
	void listGivesOnlyTheConnectorsOfTheOwnerWhenAnotherOwnerHasAConnectorWithANameThatDiffersOnlyInCase()
			throws JSONException {
		Owner owner = anOwner();
		Owner other = anOwner();
		Listed beta = make(owner, "beta");
		Listed alpha = make(owner, "Alpha");
		Listed alphaOfTheOther = make(other, "alpha");

		MvcTestResult list = ConnectorRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheOther = ConnectorRequests.list(mvc, other.sessionJwt());

		assertEntries("the list of the owner", list, alpha, beta);
		assertEntries("the list of the other owner", listOfTheOther, alphaOfTheOther);
	}

	/**
	 * The first make has a description, a time limit, the TLS certificate check off, a public value and 2 protected
	 * values; the second make has only the necessary fields, so its description is {@code null}.
	 */
	@Test
	void listGivesExactlyTheFieldsOfAListEntryAndNoProtectedValueWhenAConnectorHasProtectedValues()
			throws JSONException {
		Owner owner = anOwner();
		String apiKey = secretValue();
		String secret = secretValue();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(),
				Map.of("url", "https://desk.example.org", "apiKey", apiKey, "team", "blue", "$secret", secret));
		body.put("description", "The desk of the production.");
		body.put("timeoutSeconds", 45);
		body.put("tlsCertificateCheck", false);
		String prodKey = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
		Listed lab = make(owner, "Desk Lab");

		MvcTestResult list = ConnectorRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, lab, new Listed(prodKey, "Desk Prod", "The desk of the production.",
				owner.invokerKey(), owner.username()));
		assertThat(LoginRequests.bodyOf(list)).as("the body of the list").doesNotContain(apiKey)
			.doesNotContain(secret);
	}

	/**
	 * The makes are in the order {@code beta}, {@code Alpha}, {@code Gamma}, {@code delta}. An order that is
	 * case-sensitive puts each upper-case first letter before each lower-case first letter and gives {@code Alpha},
	 * {@code Gamma}, {@code beta}, {@code delta}, so only an order that is not case-sensitive gives {@code Alpha},
	 * {@code beta}, {@code delta}, {@code Gamma}.
	 */
	@Test
	void listOrdersTheConnectorsByNameNotCaseSensitiveWhenTheNamesDifferInCase() throws JSONException {
		Owner owner = anOwner();
		Listed beta = make(owner, "beta");
		Listed alpha = make(owner, "Alpha");
		Listed gamma = make(owner, "Gamma");
		Listed delta = make(owner, "delta");

		MvcTestResult list = ConnectorRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, alpha, beta, delta, gamma);
	}

	/**
	 * The tenant admin makes {@code beta} and {@code Alpha}, and another OpenCelium user makes {@code alpha}. The
	 * tenant admin can read the connector of the other OpenCelium user, but the list holds only the connectors that it
	 * owns or that are shared with it.
	 */
	@Test
	void listGivesOnlyTheOwnConnectorsWhenTheTenantAdminListsAndAnotherOwnerHasAConnector() throws JSONException {
		Owner admin = theTenantAdmin();
		Owner other = anOwner();
		Listed beta = make(admin, "beta");
		Listed alpha = make(admin, "Alpha");
		Listed alphaOfTheOther = make(other, "alpha");
		assertThat(ConnectorRequests.read(mvc, admin.sessionJwt(), alphaOfTheOther.key()))
			.as("the read of the tenant admin of the connector of the other owner").hasStatusOk();

		MvcTestResult list = ConnectorRequests.list(mvc, admin.sessionJwt());

		assertEntries("the list of the tenant admin", list, alpha, beta);
	}

	/** Another OpenCelium user has a connector without an ACL entry. */
	@Test
	void listGivesAnEmptyArrayWhenTheOpenCeliumUserHasNoConnector() throws JSONException {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		make(anOwner(), "Desk Prod");

		MvcTestResult list = ConnectorRequests.list(mvc, user.sessionJwt());

		assertEntries("the list", list);
	}

	/**
	 * No endpoint writes an ACL entry of a connector yet, and without an ACL entry 1 list never holds 2 connectors with
	 * connector names that differ only in upper case and lower case, because the connector names of 1 owner differ also
	 * in lower case. So the test writes 1 ACL entry for each OpenCelium user of the tenant into the 2 stored connectors,
	 * in the stored form of the access control, and a third OpenCelium user lists them. The reads of the third
	 * OpenCelium user show that core accepts the written entries.
	 * <p>
	 * The owner with the higher username is stored first and makes its connector {@code Desk} first. Then the owner with
	 * the lower username is stored and makes {@code desk}. The connector key is random, so the test then gives the lower
	 * of the 2 connector keys to {@code Desk} and the higher to {@code desk}, in binary order, the order in which
	 * MongoDB compares 2 texts. Thus an order by the connector name that is case-sensitive, by the order of the makes,
	 * by the order of the users or by the connector key puts {@code Desk} first, and only the order by the username of
	 * the owner puts {@code desk} first.
	 */
	@Test
	void listOrdersConnectorsWithNamesThatDifferOnlyInCaseByTheUsernameOfTheOwnerWhenBothAreShared()
			throws JSONException {
		String suffix = HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		Owner higher = anOwnerNamed("ownerb" + suffix);
		Listed madeUpperCaseDesk = make(higher, "Desk");
		Owner lower = anOwnerNamed("ownera" + suffix);
		Listed madeLowerCaseDesk = make(lower, "desk");
		List<Listed> keyed = withTheKeysInBinaryOrder(madeUpperCaseDesk, madeLowerCaseDesk);
		Listed upperCaseDesk = keyed.get(0);
		Listed lowerCaseDesk = keyed.get(1);
		shareWithEachUser(upperCaseDesk.key());
		shareWithEachUser(lowerCaseDesk.key());
		LoggedInUser lister = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		assertThat(ConnectorRequests.read(mvc, lister.sessionJwt(), upperCaseDesk.key()))
			.as("the read of the shared connector Desk").hasStatusOk();
		assertThat(ConnectorRequests.read(mvc, lister.sessionJwt(), lowerCaseDesk.key()))
			.as("the read of the shared connector desk").hasStatusOk();

		MvcTestResult list = ConnectorRequests.list(mvc, lister.sessionJwt());

		assertEntries("the list of the third OpenCelium user", list, lowerCaseDesk, upperCaseDesk);
	}

	/**
	 * Asserts that the list has the status code 200, the media type {@code application/json} and exactly the entries
	 * in their order, each with exactly the fields of a list entry.
	 */
	private static void assertEntries(String description, MvcTestResult list, Listed... entries)
			throws JSONException {
		assertThat(list).as(description).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		ArrayNode expected = JSON.createArrayNode();
		for (Listed entry : entries) {
			ObjectNode item = expected.addObject();
			item.put("key", entry.key());
			item.put("name", entry.name());
			if (entry.description() == null) {
				item.putNull("description");
			}
			else {
				item.put("description", entry.description());
			}
			item.put("invoker", entry.invoker());
			item.put("owner", entry.owner());
		}
		JSONAssert.assertEquals(description, expected.toString(), LoginRequests.bodyOf(list),
				JSONCompareMode.STRICT);
	}

	/**
	 * Makes a connector of the owner with the connector name, the invoker of the owner and only the necessary values,
	 * and gives its expected list entry, without a description.
	 */
	private Listed make(Owner owner, String name) {
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
		return new Listed(key, name, null, owner.invokerKey(), owner.username());
	}

	/**
	 * Gives the lower of the 2 connector keys of the makes to the first stored connector and the higher to the second,
	 * and gives their expected list entries in the same order. The connector keys are base64url texts in ASCII, so
	 * {@link String#compareTo} gives the order in which MongoDB compares them. The connector key is the document ID,
	 * which an update cannot change, so the test removes both documents and writes them again with the new keys, the
	 * first connector first, so that the order of the stored documents stays the order of the makes. Each key stays a
	 * key that core made, and no other document holds a connector key.
	 */
	private List<Listed> withTheKeysInBinaryOrder(Listed first, Listed second) {
		boolean inOrder = first.key().compareTo(second.key()) < 0;
		String lowerKey = inOrder ? first.key() : second.key();
		String higherKey = inOrder ? second.key() : first.key();
		Document storedFirst = mongo.getCollection(CONNECTORS).findOneAndDelete(new Document("_id", first.key()));
		Document storedSecond = mongo.getCollection(CONNECTORS).findOneAndDelete(new Document("_id", second.key()));
		assertThat(storedFirst).as("the stored connector %s", first.name()).isNotNull();
		assertThat(storedSecond).as("the stored connector %s", second.name()).isNotNull();
		storedFirst.put("_id", lowerKey);
		storedSecond.put("_id", higherKey);
		mongo.getCollection(CONNECTORS).insertOne(storedFirst);
		mongo.getCollection(CONNECTORS).insertOne(storedSecond);
		return List.of(first.withKey(lowerKey), second.withKey(higherKey));
	}

	/** Adds 1 ACL entry with the access level view for each OpenCelium user of the tenant to the stored connector. */
	private void shareWithEachUser(String key) {
		Document entry = new Document(StoredAclForm.KIND, SubjectKind.EVERYONE.stored()).append(StoredAclForm.LEVEL,
				StoredAclForm.storedLevel(AccessLevel.VIEW));
		long changed = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", key), new Document("$push", new Document(StoredAclForm.ACL, entry)))
			.getModifiedCount();
		assertThat(changed).as("the stored connectors with the new ACL entry").isEqualTo(1L);
	}

	/** A new OpenCelium user, logged in, with the username that the database holds and its connector invoker. */
	private Owner anOwner() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return new Owner(user.sessionJwt(), stored.username(), uploadTheConnectorInvoker(user.sessionJwt()));
	}

	/** A new OpenCelium user with the username, stored now and logged in, with its connector invoker. */
	private Owner anOwnerNamed(String username) {
		String password = "Pw-" + UUID.randomUUID();
		UserFixture.aUser(username, password).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user %s", username).hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(login);
		return new Owner(sessionJwt, username, uploadTheConnectorInvoker(sessionJwt));
	}

	/** The default admin of the setup, logged in, with its connector invoker. */
	private Owner theTenantAdmin() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		return new Owner(sessionJwt, SetupContext.DEFAULT_ADMIN_USERNAME, uploadTheConnectorInvoker(sessionJwt));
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
	 * The expected list entry of 1 connector.
	 *
	 * @param key         the connector key
	 * @param name        the connector name
	 * @param description the description, or {@code null}
	 * @param invoker     the invoker key
	 * @param owner       the username of the owner
	 */
	private record Listed(String key, String name, String description, String invoker, String owner) {

		/** The same entry with another connector key. */
		Listed withKey(String newKey) {
			return new Listed(newKey, name, description, invoker, owner);
		}

	}

}
