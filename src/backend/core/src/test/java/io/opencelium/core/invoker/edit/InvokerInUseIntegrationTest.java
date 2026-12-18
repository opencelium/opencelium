package io.opencelium.core.invoker.edit;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocument;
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
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * Core does not delete an invoker that a connector of the current tenant uses. The delete of 1 invoker with
 * {@code DELETE /api/invokers/{key}}, or of a list with {@code POST /api/invokers/delete}, then gets the status code
 * 409 with the error {@code invoker-in-use}. Its field {@code keys} names each invoker key of the request that a
 * connector uses, and the response names no connector: no connector key, no connector name and no owner of a
 * connector, because the connector can belong to another OpenCelium user. A connector of each owner counts. Core
 * deletes nothing: each invoker of the request stays with the same read and the same revision number, also an invoker
 * of the list that no connector uses.
 * <p>
 * Core examines the access to each invoker first, so the status codes 404 and 403 of the access rules of the invokers
 * come before 409. Only the connectors that exist count: after the delete of its last connector, the delete of the
 * invoker gives 204. A connector of another tenant does not count.
 * <p>
 * The invoker of the connectors is {@link InvokerFiles#connectorExample()}: a connector of it needs a value of the
 * protected item {@code apiKey}. The OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class InvokerInUseIntegrationTest {

	private static final String INVOKERS = "invokers";

	private static final String CONNECTORS = "connectors";

	private static final String IN_USE_CODE = "invoker-in-use";

	private static final String NOT_FOUND_CODE = "invoker-not-found";

	private static final String ACCESS_DENIED_CODE = "access-denied";

	private static final String VIEW = "view";

	/** A tenant of the same database that no request of the self-host mode reaches. */
	private static final String OTHER_TENANT = "tenant-a";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerInUseIntegrationTest.class, () -> dataDir);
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
	void deleteGivesInvokerInUseThatNamesTheInvokerKeyAndDeletesNothingWhenAConnectorOfTheOwnerUsesTheInvoker()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		String invokerKey = uploadTheConnectorInvoker(owner);
		String connectorKey = makeConnector(owner, invokerKey, "Desk Prod");
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, invokerKey);

		MvcTestResult delete = InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey);

		assertInUse(delete, List.of(invokerKey));
		assertNamesNoConnector(delete, owner, connectorKey, "Desk Prod");
		InvokerChanges.assertUnchanged(mvc, owner, invokerKey, before);
		assertStored(invokerKey);
		assertThat(ConnectorRequests.read(mvc, owner.sessionJwt(), connectorKey)).as("the read of the connector")
			.hasStatusOk();
	}

	/**
	 * The owner shares the invoker at {@code view} with another OpenCelium user, who makes a connector of it. The owner
	 * cannot see that connector, and the response does not show it.
	 */
	@Test
	void deleteGivesInvokerInUseThatNamesNoConnectorWhenAConnectorOfAnotherOpenCeliumUserUsesTheInvoker()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser other = logInANewUser();
		String invokerKey = uploadTheConnectorInvoker(owner);
		share(owner, invokerKey, other, VIEW);
		String connectorKey = makeConnector(other, invokerKey, "Tracker Of Another User");
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, invokerKey);

		MvcTestResult delete = InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey);

		assertInUse(delete, List.of(invokerKey));
		assertNamesNoConnector(delete, other, connectorKey, "Tracker Of Another User");
		InvokerChanges.assertUnchanged(mvc, owner, invokerKey, before);
		assertStored(invokerKey);
		assertThat(ConnectorRequests.read(mvc, other.sessionJwt(), connectorKey))
			.as("the read of the connector of the other OpenCelium user")
			.hasStatusOk();
	}

	/**
	 * The list has 2 invokers that a connector uses and 1 invoker that no connector uses. Core deletes no invoker of the
	 * list, also not the invoker without a connector.
	 */
	@Test
	void deleteListGivesInvokerInUseThatNamesOnlyTheKeysInUseAndDeletesNothingWhenTheListAlsoHasAnInvokerWithoutAConnector()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		String firstUsed = uploadTheConnectorInvoker(owner);
		String secondUsed = uploadTheConnectorInvoker(owner);
		String unused = InvokerChanges.uploadExample(mvc, owner);
		String firstConnector = makeConnector(owner, firstUsed, "Desk One");
		String secondConnector = makeConnector(owner, secondUsed, "Desk Two");
		InvokerChanges.Read firstBefore = InvokerChanges.read(mvc, owner, firstUsed);
		InvokerChanges.Read secondBefore = InvokerChanges.read(mvc, owner, secondUsed);
		InvokerChanges.Read unusedBefore = InvokerChanges.read(mvc, owner, unused);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), unused, firstUsed, secondUsed);

		assertInUse(delete, List.of(firstUsed, secondUsed));
		assertNamesNoConnector(delete, owner, firstConnector, "Desk One");
		assertNamesNoConnector(delete, owner, secondConnector, "Desk Two");
		InvokerChanges.assertUnchanged(mvc, owner, firstUsed, firstBefore);
		InvokerChanges.assertUnchanged(mvc, owner, secondUsed, secondBefore);
		InvokerChanges.assertUnchanged(mvc, owner, unused, unusedBefore);
		assertStored(firstUsed);
		assertStored(secondUsed);
		assertStored(unused);
	}

	/**
	 * An OpenCelium user without an access level on the invoker gets the response of an unknown invoker key. The delete
	 * of the owner after it shows that a connector uses the invoker.
	 */
	@Test
	void deleteGivesInvokerNotFoundBeforeInvokerInUseWhenTheSenderHasNoAccessLevelOnTheInvoker()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser stranger = logInANewUser();
		String invokerKey = uploadTheConnectorInvoker(owner);
		makeConnector(owner, invokerKey, "Desk Prod");
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, invokerKey);

		MvcTestResult deleteOfStranger = InvokerRequests.delete(mvc, stranger.sessionJwt(), invokerKey);

		LoginRequests.assertProblem(deleteOfStranger, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		InvokerChanges.assertUnchanged(mvc, owner, invokerKey, before);
		assertInUse(InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey), List.of(invokerKey));
	}

	/**
	 * The list has an invoker that a connector uses and an invoker key that no invoker has. The second delete, of the
	 * invoker in use alone, shows that a connector uses it.
	 */
	@Test
	void deleteListGivesInvokerNotFoundThatNamesOnlyTheUnknownKeyBeforeInvokerInUseWhenTheListAlsoHasAnInvokerInUse()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		String used = uploadTheConnectorInvoker(owner);
		makeConnector(owner, used, "Desk Prod");
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, used);
		String unknown = unknownKey();

		MvcTestResult delete = InvokerRequests.deleteList(mvc, owner.sessionJwt(), used, unknown);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(keysOf(delete)).as("the keys of the response").containsExactly(unknown);
		InvokerChanges.assertUnchanged(mvc, owner, used, before);
		assertStored(used);
		assertInUse(InvokerRequests.deleteList(mvc, owner.sessionJwt(), used), List.of(used));
	}

	/**
	 * The OpenCelium user has {@code view} on the invoker of another owner and made a connector of it. Its delete gets
	 * the refusal of the access control. The delete of the owner after it shows that a connector uses the invoker.
	 */
	@Test
	void deleteGivesAccessDeniedBeforeInvokerInUseWhenTheSenderHasOnlyViewOnTheInvokerInUse() throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String invokerKey = uploadTheConnectorInvoker(owner);
		share(owner, invokerKey, user, VIEW);
		makeConnector(user, invokerKey, "Desk Of The User");
		InvokerChanges.Read before = InvokerChanges.read(mvc, owner, invokerKey);

		MvcTestResult delete = InvokerRequests.delete(mvc, user.sessionJwt(), invokerKey);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		InvokerChanges.assertUnchanged(mvc, owner, invokerKey, before);
		assertStored(invokerKey);
		assertInUse(InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey), List.of(invokerKey));
	}

	/**
	 * The list of the OpenCelium user has its own invoker and an invoker of another owner with {@code view}, and a
	 * connector of the user uses each of them. The refusal of the access control names only the invoker with
	 * {@code view}. The second delete, of the own invoker alone, shows that a connector uses it.
	 */
	@Test
	void deleteListGivesAccessDeniedThatNamesTheViewKeyBeforeInvokerInUseWhenEachInvokerOfTheListIsInUse()
			throws JSONException {
		LoggedInUser owner = logInANewUser();
		LoggedInUser user = logInANewUser();
		String sharedKey = uploadTheConnectorInvoker(owner);
		share(owner, sharedKey, user, VIEW);
		String ownKey = uploadTheConnectorInvoker(user);
		makeConnector(user, sharedKey, "Desk Of The Owner");
		makeConnector(user, ownKey, "Desk Of The User");
		InvokerChanges.Read sharedBefore = InvokerChanges.read(mvc, owner, sharedKey);
		InvokerChanges.Read ownBefore = InvokerChanges.read(mvc, user, ownKey);

		MvcTestResult delete = InvokerRequests.deleteList(mvc, user.sessionJwt(), ownKey, sharedKey);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertThat(keysOf(delete)).as("the keys of the response").containsExactly(sharedKey);
		InvokerChanges.assertUnchanged(mvc, owner, sharedKey, sharedBefore);
		InvokerChanges.assertUnchanged(mvc, user, ownKey, ownBefore);
		assertStored(sharedKey);
		assertStored(ownKey);
		assertInUse(InvokerRequests.deleteList(mvc, user.sessionJwt(), ownKey), List.of(ownKey));
	}

	/** The steps of the hand test: the refused delete, the delete of the connector, then the delete of the invoker. */
	@Test
	void deleteGivesNoContentAndTheInvokerIsGoneWhenTheOwnerDeletesTheConnectorAfterInvokerInUse() {
		LoggedInUser owner = logInANewUser();
		String invokerKey = uploadTheConnectorInvoker(owner);
		String connectorKey = makeConnector(owner, invokerKey, "Desk Prod");
		assertInUse(InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey), List.of(invokerKey));
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connectorKey)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult delete = InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey);

		assertThat(delete).as("the delete of the invoker without a connector").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, invokerKey);
	}

	/**
	 * In the self-host mode no request runs for another tenant, so the test moves the connector to another tenant of
	 * the same database with the plain template: the tenant-document access never moves a document to another tenant.
	 * The refused delete before the move shows that the connector blocked the delete while it was in the tenant of the
	 * invoker.
	 */
	@Test
	void deleteGivesNoContentAndKeepsTheConnectorWhenOnlyAConnectorOfAnotherTenantUsesTheInvoker() {
		LoggedInUser owner = logInANewUser();
		String invokerKey = uploadTheConnectorInvoker(owner);
		String connectorKey = makeConnector(owner, invokerKey, "Desk Prod");
		assertInUse(InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey), List.of(invokerKey));
		UpdateResult moved = mongo.updateFirst(query(where("_id").is(connectorKey)),
				Update.update(TenantDocument.TENANT_ID, OTHER_TENANT), CONNECTORS);
		assertThat(moved.getModifiedCount()).as("the moved connector").isEqualTo(1L);

		MvcTestResult delete = InvokerRequests.delete(mvc, owner.sessionJwt(), invokerKey);

		assertThat(delete).as("the delete of the invoker").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, invokerKey);
		assertThat(mongo.getCollection(CONNECTORS)
			.countDocuments(new Document("_id", connectorKey).append(TenantDocument.TENANT_ID, OTHER_TENANT)))
			.as("the stored connector of the other tenant")
			.isEqualTo(1L);
	}

	/** The response is 409 with {@code invoker-in-use}, and its field {@code keys} names exactly the invoker keys. */
	private static void assertInUse(MvcTestResult delete, List<String> keys) {
		LoginRequests.assertProblem(delete, HttpStatus.CONFLICT, IN_USE_CODE);
		assertThat(keysOf(delete)).as("the invoker keys in use of the response").containsExactlyInAnyOrderElementsOf(
				keys);
	}

	/** The response holds no connector key, no connector name, and no username or user ID of the connector owner. */
	private void assertNamesNoConnector(MvcTestResult delete, LoggedInUser connectorOwner, String connectorKey,
			String connectorName) {
		assertThat(LoginRequests.bodyOf(delete)).as("the body of the response")
			.doesNotContain(connectorKey)
			.doesNotContain(connectorName)
			.doesNotContain(usernameOf(connectorOwner))
			.doesNotContain(connectorOwner.userId());
	}

	/**
	 * The read of the owner gives 404 and {@code invoker-not-found}, and the database keeps no document with the invoker
	 * key.
	 */
	private void assertGone(LoggedInUser owner, String key) {
		LoginRequests.assertProblem(InvokerRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND_CODE);
		assertThat(mongo.getCollection(INVOKERS).countDocuments(new Document("_id", key)))
			.as("the stored documents of the deleted invoker").isZero();
	}

	private void assertStored(String key) {
		assertThat(mongo.getCollection(INVOKERS).countDocuments(new Document("_id", key)))
			.as("the stored documents of the kept invoker %s", key).isEqualTo(1L);
	}

	/** A share by the owner with the username of the OpenCelium user, which must succeed. */
	private void share(LoggedInUser owner, String key, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share with the level %s", level)
			.hasStatusOk();
	}

	/** Uploads {@link InvokerFiles#connectorExample()} for the OpenCelium user and gives its invoker key. */
	private String uploadTheConnectorInvoker(LoggedInUser user) {
		return InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
	}

	/** Makes a connector of the OpenCelium user with the invoker and a new value of {@code apiKey}, and gives its key. */
	private String makeConnector(LoggedInUser user, String invokerKey, String name) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, user.sessionJwt(),
				ConnectorRequests.body(name, invokerKey, Map.of("apiKey", "Key-" + UUID.randomUUID())).toString()));
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** The field {@code keys} of an error response. */
	private static List<String> keysOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.keys");
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
