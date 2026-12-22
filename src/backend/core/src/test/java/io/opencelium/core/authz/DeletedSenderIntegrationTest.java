package io.opencelium.core.authz;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A session JWT stays valid until it expires, also after the delete of its OpenCelium user. In the self-host mode, a
 * deleted sender with a valid session JWT gets the status code 401 at each request that keeps data for the sender, and
 * core keeps nothing: the upload and the make of an invoker, the make of a connector, the set of its icon, the start of
 * a TOTP setup, and the delete of an OpenCelium user. The removal of its icon has the same rule as the set, so it also
 * gets 401. The response has the header {@code WWW-Authenticate} and no body, as for a request without a valid token;
 * the TOTP setup gives the problem {@code session-ended}. A sender whose user document has the delete mark, because its
 * delete did not reach its end, gets the same response as a deleted sender. A request without such a rule, for example
 * the list of the invokers, still accepts the session JWT.
 * <p>
 * Each case logs in its own new OpenCelium users. Then the default admin deletes the sender of the case through the
 * endpoint, or the test puts the delete mark on its user document, as the first write of a delete does.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class DeletedSenderIntegrationTest {

	private static final String INVOKERS = "invokers";

	private static final String CONNECTORS = "connectors";

	private static final String ICONS = "icons";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String SESSION_ENDED = "session-ended";

	/** The field of the user document with the delete mark: the user ID of the sender of the delete. */
	private static final String STORED_DELETE_MARK = "deleteMark";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, DeletedSenderIntegrationTest.class, () -> dataDir);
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
	void uploadGivesStatus401WithoutABodyAndKeepsNoInvokerWhenTheSenderIsDeleted() {
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);

		MvcTestResult upload = uploadAnInvoker(sender);

		assertDeletedSenderAnswer(upload);
		assertThat(ownedBy(sender, INVOKERS)).as("the invokers of the deleted sender").isZero();
	}

	@Test
	void uploadGivesStatus401WithoutABodyAndKeepsNoInvokerWhenTheSenderHasTheDeleteMark() {
		LoggedInUser sender = logInANewMember();
		putTheDeleteMarkOn(sender);

		MvcTestResult upload = uploadAnInvoker(sender);

		assertDeletedSenderAnswer(upload);
		assertThat(ownedBy(sender, INVOKERS)).as("the invokers of the sender with the delete mark").isZero();
	}

	@Test
	void makeOfAnInvokerGivesStatus401WithoutABodyAndKeepsNoInvokerWhenTheSenderIsDeleted() {
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);

		MvcTestResult make = InvokerRequests.make(mvc, sender.sessionJwt(), InvokerFiles.exampleJsonForm());

		assertDeletedSenderAnswer(make);
		assertThat(ownedBy(sender, INVOKERS)).as("the invokers of the deleted sender").isZero();
	}

	/** Each OpenCelium user has the access level view on the invoker, and the body keeps all rules of a make. */
	@Test
	void makeOfAConnectorGivesStatus401WithoutABodyAndKeepsNoConnectorAndNoSecretWhenTheSenderIsDeleted() {
		String invokerKey = aConnectorInvokerSharedWithEachUser();
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, sender.sessionJwt(),
				ConnectorRequests
					.body("Desk Prod", invokerKey,
							Map.of("url", "https://desk.example.org", "apiKey", "Key-" + UUID.randomUUID()))
					.toString());

		assertDeletedSenderAnswer(make);
		assertThat(ownedBy(sender, CONNECTORS)).as("the connectors of the deleted sender").isZero();
		assertThat(secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	@Test
	void setOfTheIconGivesStatus401WithoutABodyAndKeepsNoIconWhenTheSenderIsDeleted() {
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);

		MvcTestResult setAsMe = setTheIcon(sender, IconRequests.ME);
		MvcTestResult setByUserId = setTheIcon(sender, sender.userId());

		assertDeletedSenderAnswer(setAsMe);
		assertDeletedSenderAnswer(setByUserId);
		assertThat(iconsOf(sender)).as("the icons of the deleted sender").isZero();
	}

	@Test
	void setOfTheIconGivesStatus401WithoutABodyAndKeepsNoIconWhenTheSenderHasTheDeleteMark() {
		LoggedInUser sender = logInANewMember();
		putTheDeleteMarkOn(sender);

		MvcTestResult set = setTheIcon(sender, IconRequests.ME);

		assertDeletedSenderAnswer(set);
		assertThat(iconsOf(sender)).as("the icons of the sender with the delete mark").isZero();
	}

	@Test
	void removalOfTheIconGivesStatus401WithoutABodyWhenTheSenderIsDeleted() {
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);

		MvcTestResult removal = IconRequests.delete(mvc, sender.sessionJwt(), IconRequests.USERS, IconRequests.ME);

		assertDeletedSenderAnswer(removal);
	}

	@Test
	void startOfATotpSetupGivesStatus401SessionEndedAndKeepsNoSecretWhenTheSenderIsDeleted() {
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);
		Set<String> secretsBefore = secretIds();

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sender.sessionJwt());

		LoginRequests.assertProblem(setup, HttpStatus.UNAUTHORIZED, SESSION_ENDED);
		assertThat(secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	@Test
	void startOfATotpSetupGivesStatus401SessionEndedAndKeepsNoSecretWhenTheSenderHasTheDeleteMark() {
		LoggedInUser sender = logInANewMember();
		putTheDeleteMarkOn(sender);
		Set<String> secretsBefore = secretIds();

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sender.sessionJwt());

		LoginRequests.assertProblem(setup, HttpStatus.UNAUTHORIZED, SESSION_ENDED);
		assertThat(secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	@Test
	void deleteOfAUserGivesStatus401WithoutABodyAndKeepsTheUserWhenTheSenderIsADeletedAdmin() {
		LoggedInUser user = logInANewMember();
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		deleteAsTheDefaultAdmin(sender);
		UserDocument userBefore = mongo.findById(user.userId(), UserDocument.class);
		assertThat(userBefore).as("the user document before the request").isNotNull();

		MvcTestResult delete = UserRequests.delete(mvc, sender.sessionJwt(), user.userId());

		assertDeletedSenderAnswer(delete);
		assertThat(mongo.findById(user.userId(), UserDocument.class)).as("the user document after the request")
			.isEqualTo(userBefore);
	}

	@Test
	void listOfTheInvokersGivesStatus200WhenTheSenderIsDeleted() {
		LoggedInUser sender = logInANewMember();
		deleteAsTheDefaultAdmin(sender);

		MvcTestResult list = InvokerRequests.list(mvc, sender.sessionJwt());

		assertThat(list).as("the list of the invokers of the deleted sender").hasStatusOk();
	}

	private LoggedInUser logInANewMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Deletes the OpenCelium user through the endpoint, after its login, so that its session JWT is still valid. */
	private void deleteAsTheDefaultAdmin(LoggedInUser user) {
		MvcTestResult delete = UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId());
		assertThat(delete).as("the delete of the sender by the default admin").hasStatus(HttpStatus.NO_CONTENT);
	}

	/** Puts the delete mark on the user document, as a delete that stops before its end leaves it. */
	private void putTheDeleteMarkOn(LoggedInUser user) {
		long marked = mongo
			.updateFirst(new Query(where("_id").is(user.userId())),
					new Update().set(STORED_DELETE_MARK, new ObjectId().toHexString()), UserDocument.class)
			.getModifiedCount();
		assertThat(marked).as("the user documents with the new delete mark").isEqualTo(1);
	}

	/**
	 * A new OpenCelium user with the role {@code MEMBER} uploads {@link InvokerFiles#connectorExample()} and gives each
	 * OpenCelium user the access level {@code view} on it.
	 *
	 * @return the invoker key
	 */
	private String aConnectorInvokerSharedWithEachUser() {
		LoggedInUser owner = logInANewMember();
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), invokerKey,
				InvokerRequests.shareWithEveryoneBody("view")))
			.as("the share of the invoker with each OpenCelium user").hasStatusOk();
		return invokerKey;
	}

	private MvcTestResult uploadAnInvoker(LoggedInUser sender) {
		return InvokerRequests.upload(mvc, sender.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));
	}

	private MvcTestResult setTheIcon(LoggedInUser sender, String id) {
		return IconRequests.putPng(mvc, sender.sessionJwt(), IconRequests.USERS, id, ImageFiles.png(32, 32));
	}

	/** The answer to a request without a valid token: 401, the header {@code WWW-Authenticate} and no body. */
	private static void assertDeletedSenderAnswer(MvcTestResult answer) {
		assertThat(answer).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(answer).bodyText().isEmpty();
	}

	/** The number of the invokers or the connectors that the OpenCelium user owns. */
	private long ownedBy(LoggedInUser user, String collection) {
		return mongo.getCollection(collection).countDocuments(new Document("owner", user.userId()));
	}

	private long iconsOf(LoggedInUser user) {
		return mongo.getCollection(ICONS)
			.countDocuments(new Document("_id", IconRequests.USERS + ":" + user.userId()));
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

}
