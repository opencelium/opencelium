package io.opencelium.core.authz;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.EnumSource.Mode;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// A lock does not end a session JWT, but a change stays after it. So core reads the sender from the database for each
/// change of a workflow, a connector, an invoker and a global variable, and for each change of their ACL entries. A
/// locked sender gets 403 and `access-denied`, also as the owner, and core keeps nothing.
///
/// Each case makes its own resource. The default admin then locks, deletes or changes the sender.
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class LockedSenderChangeIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String LOCK = "{\"locked\": true}";

	private static final String UNLOCK = "{\"locked\": false}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String TENANT_SECRETS = "tenant_secrets";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LockedSenderChangeIntegrationTest.class, () -> dataDir);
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
	StepBeforeTheBody body;

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	/// The same request passes after the unlock, so only the lock refuses it.
	@ParameterizedTest(name = "{0} by {1}")
	@MethodSource("changesAndSenders")
	void changeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLocked(Change change, Sender by) {
		LoggedInUser owner = aMember();
		String key = change.make(mvc, mongo, owner);
		LoggedInUser sender = senderOf(change, by, owner, key);
		String request = change.bodyFor(mvc, owner, key);
		Kept before = keptOf(change, key);
		change(sender, LOCK);

		MvcTestResult whileLocked = change.send(mvc, sender, key, FIRST_ETAG, request);

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(change, key)).as("the stored resource and the secrets").isEqualTo(before);
		change(sender, UNLOCK);
		assertThat(change.send(mvc, sender, key, FIRST_ETAG, request)).as("the change after the unlock").hasStatusOk();
		assertThat(keptOf(change, key).resource()).as("the stored resource after the unlock")
			.isNotEqualTo(before.resource());
	}

	@ParameterizedTest(name = "{0} by {1}")
	@MethodSource("changesAndSenders")
	void changeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLockedWhileTheBodyArrives(Change change, Sender by) {
		LoggedInUser owner = aMember();
		String key = change.make(mvc, mongo, owner);
		LoggedInUser sender = senderOf(change, by, owner, key);
		String request = change.bodyFor(mvc, owner, key);
		Kept before = keptOf(change, key);
		body.set(() -> change(sender, LOCK));

		MvcTestResult response = change.send(mvc, sender, key, FIRST_ETAG, request);

		assertThat(body.isWaiting()).as("the lock still waits for the body").isFalse();
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(change, key)).as("the stored resource and the secrets").isEqualTo(before);
	}

	static Stream<Arguments> changesAndSenders() {
		return Stream.of(Change.values())
			.flatMap(change -> Stream.of(Sender.values()).map(sender -> arguments(change, sender)));
	}

	/// The answer must not show a locked sender whether its revision number is the stored one.
	@ParameterizedTest(name = "{0} by {1}")
	@MethodSource("editsAndSenders")
	void changeGivesAccessDeniedBeforeTheErrorOfTheRevisionNumberWhenTheSenderIsLocked(Change change, Sender by) {
		LoggedInUser owner = aMember();
		String key = change.make(mvc, mongo, owner);
		LoggedInUser sender = senderOf(change, by, owner, key);
		String request = change.bodyFor(mvc, owner, key);
		change(sender, LOCK);

		for (String ifMatch : new String[] { null, "\"7\"" }) {
			LoginRequests.assertProblem(change.send(mvc, sender, key, ifMatch, request), HttpStatus.FORBIDDEN,
					ACCESS_DENIED);
		}
	}

	static Stream<Arguments> editsAndSenders() {
		return changesAndSenders().filter(arguments -> !((Change) arguments.get()[0]).isShare());
	}

	/// A 403 would show a locked sender that the key exists.
	@ParameterizedTest
	@EnumSource
	void changeGivesTheErrorOfAnUnknownKeyWhenTheLockedSenderHasNoAccess(Change change) {
		LoggedInUser owner = aMember();
		String key = change.make(mvc, mongo, owner);
		LoggedInUser stranger = aMember();
		String request = change.bodyFor(mvc, owner, key);
		change(stranger, LOCK);

		MvcTestResult response = change.send(mvc, stranger, key, FIRST_ETAG, request);

		LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, change.notFound);
	}

	/// The ACL entry for everyone stays after the delete of 1 OpenCelium user.
	@ParameterizedTest
	@EnumSource(mode = Mode.MATCH_NONE, names = "SHARE_.*")
	void changeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeletedAndTheEntryIsForEveryone(
			Change change) {
		LoggedInUser owner = aMember();
		String key = change.make(mvc, mongo, owner);
		setEntries(change, key, everyoneEntry("edit"));
		LoggedInUser sender = aMember();
		String request = change.bodyFor(mvc, owner, key);
		Kept before = keptOf(change, key);
		delete(sender);

		MvcTestResult response = change.send(mvc, sender, key, FIRST_ETAG, request);

		assertDeletedSenderAnswer(response);
		assertThat(keptOf(change, key)).as("the stored resource and the secrets").isEqualTo(before);
	}

	/// The session JWT of the sender keeps the role `ADMIN`, and the sender has no ACL entry.
	@ParameterizedTest(name = "{0} after {1}")
	@MethodSource("editsAndChangesOfAnAdmin")
	void changeGivesAccessDeniedAndKeepsNothingWhenOnlyTheSessionJwtMakesTheSenderATenantAdmin(Change change,
			String changeOfTheAdmin) {
		LoggedInUser owner = aMember();
		String key = change.make(mvc, mongo, owner);
		LoggedInUser admin = anAdmin();
		String request = change.bodyFor(mvc, owner, key);
		Kept before = keptOf(change, key);
		change(admin, changeOfTheAdmin);

		MvcTestResult response = change.send(mvc, admin, key, FIRST_ETAG, request);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(change, key)).as("the stored resource and the secrets").isEqualTo(before);
	}

	static Stream<Arguments> editsAndChangesOfAnAdmin() {
		return Stream.of(Change.values())
			.filter(change -> !change.isShare())
			.flatMap(change -> Stream.of(LOCK, NO_ADMIN_ROLE).map(ofTheAdmin -> arguments(change, ofTheAdmin)));
	}

	/// The access level of an owner comes from no role.
	@ParameterizedTest
	@EnumSource
	void changePassesWhenTheOwnerLostOnlyTheRoleAdmin(Change change) {
		LoggedInUser owner = anAdmin();
		String key = change.make(mvc, mongo, owner);
		String request = change.bodyFor(mvc, owner, key);
		change(owner, NO_ADMIN_ROLE);

		assertThat(change.send(mvc, owner, key, FIRST_ETAG, request)).as("the change of the owner").hasStatusOk();
	}

	/// The access level of this sender also comes from an ACL entry, which the removed role does not take away.
	@ParameterizedTest
	@EnumSource(mode = Mode.MATCH_ANY, names = "SHARE_.*")
	void sharePassesWhenTheSenderLostTheRoleAdminAndItsEntryIsAdmin(Change share) {
		LoggedInUser owner = aMember();
		String key = share.make(mvc, mongo, owner);
		LoggedInUser formerAdmin = anAdmin();
		setEntries(share, key, userEntry(formerAdmin, "admin"));
		change(formerAdmin, NO_ADMIN_ROLE);

		assertThat(share.send(mvc, formerAdmin, key, FIRST_ETAG, share.bodyFor(mvc, owner, key))).as("the share")
			.hasStatusOk();
	}

	/// Core refuses the full upload, so it also keeps no invoker of the file that replaces nothing.
	@Test
	void uploadWithReplaceGivesAccessDeniedAndKeepsNoFileWhenTheOwnerIsLocked() {
		LoggedInUser owner = aMember();
		String key = InvokerChanges.uploadExample(mvc, owner);
		Document before = stored("invokers", key);
		change(owner, LOCK);

		LoginRequests.assertProblem(uploadWithReplace(owner), HttpStatus.FORBIDDEN, ACCESS_DENIED);

		assertThat(stored("invokers", key)).as("the stored invoker").isEqualTo(before);
		assertThat(invokersOf(owner)).as("the invokers of the owner").isEqualTo(1L);
		change(owner, UNLOCK);
		assertThat(uploadWithReplace(owner)).as("the upload after the unlock").hasStatusOk();
		assertThat(stored("invokers", key)).as("the replaced invoker").isNotEqualTo(before);
		assertThat(invokersOf(owner)).as("the invokers of the owner after the unlock").isEqualTo(2L);
	}

	private MvcTestResult uploadWithReplace(LoggedInUser owner) {
		return InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("tracker.xml", InvokerFiles.paginationExample()),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example()));
	}

	private long invokersOf(LoggedInUser owner) {
		return mongo.getCollection("invokers").countDocuments(new Document("owner", owner.userId()));
	}

	private LoggedInUser senderOf(Change change, Sender by, LoggedInUser owner, String key) {
		if (by == Sender.OWNER) {
			return owner;
		}
		LoggedInUser sender = aMember();
		setEntries(change, key, userEntry(sender, change.isShare() ? "admin" : "edit"));
		return sender;
	}

	private void setEntries(Change change, String key, Document... entries) {
		setEntries(mongo, change.collection, key, entries);
	}

	private static void setEntries(MongoTemplate mongo, String collection, String key, Document... entries) {
		long matched = mongo.getCollection(collection)
			.updateOne(new Document("_id", key), new Document("$set", new Document("acl", List.of(entries))))
			.getMatchedCount();
		assertThat(matched).as("the resource that gets the ACL entries").isEqualTo(1L);
	}

	private Kept keptOf(Change change, String key) {
		Set<String> secretIds = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(secretIds::add);
		return new Kept(stored(change.collection, key), secretIds);
	}

	private Document stored(String collection, String key) {
		Document stored = mongo.getCollection(collection).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored resource").isNotNull();
		return stored;
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private void change(LoggedInUser user, String changeOfTheUser) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(),
				changeOfTheUser))
			.as("the change of the OpenCelium user").hasStatusOk();
	}

	private void delete(LoggedInUser user) {
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	private static void assertDeletedSenderAnswer(MvcTestResult answer) {
		assertThat(answer).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(answer).bodyText().isEmpty();
	}

	private record Kept(Document resource, Set<String> secretIds) {

	}

	enum Sender {

		OWNER, USER_WITH_AN_ENTRY

	}

	/// Each change makes its resource with the revision number 1.
	enum Change {

		WORKFLOW(StoredWorkflows.COLLECTION, "workflow-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeWorkflow(mvc, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return WorkflowFixture.withRequestBody("Sync orders", "\"No reference\"");
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return WorkflowRequests.change(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		WORKFLOW_PART(StoredWorkflows.COLLECTION, "workflow-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeWorkflow(mvc, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return "[{\"op\": \"replace\", \"path\": \"/name\", \"value\": \"Sync orders\"}]";
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return WorkflowRequests.patch(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		CONNECTOR_FIELDS("connectors", "connector-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeConnector(mvc, mongo, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return "{\"name\": \"Desk Test\"}";
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return ConnectorRequests.changeFields(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		CONNECTOR_VALUES("connectors", "connector-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeConnector(mvc, mongo, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return "{\"values\": {\"apiKey\": \"" + aSecret() + "\"}}";
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return ConnectorRequests.changeValues(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		INVOKER("invokers", "invoker-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return InvokerChanges.uploadExample(mvc, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return InvokerChanges.withDescription(InvokerChanges.read(mvc, owner, key).body(), "The new help desk.");
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return InvokerRequests.change(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		INVOKER_OPERATION("invokers", "invoker-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return InvokerChanges.uploadExample(mvc, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return InvokerChanges.withDescription(InvokerChanges.jsonOf(InvokerChanges.read(mvc, owner, key).body())
					.at("/operations/1")
					.toString(), "The new operation.");
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return InvokerRequests.changeOperation(mvc, sender.sessionJwt(), key, "createTicket", ifMatch, body);
			}

		},

		INVOKER_PART("invokers", "invoker-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return InvokerChanges.uploadExample(mvc, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return "{\"description\": \"The new help desk.\"}";
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return InvokerRequests.patch(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		GLOBAL_VARIABLE(GlobalVariableRequests.COLLECTION, "global-variable-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeSecretVariable(mvc, owner);
			}

			@Override
			String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
				return "{\"value\": \"" + aSecret() + "\"}";
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, ifMatch, body);
			}

		},

		SHARE_OF_A_WORKFLOW(StoredWorkflows.COLLECTION, "workflow-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeWorkflow(mvc, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return WorkflowRequests.share(mvc, sender.sessionJwt(), key, body);
			}

		},

		SHARE_OF_A_CONNECTOR("connectors", "connector-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeConnector(mvc, mongo, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return ConnectorRequests.share(mvc, sender.sessionJwt(), key, body);
			}

		},

		SHARE_OF_AN_INVOKER("invokers", "invoker-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return InvokerChanges.uploadExample(mvc, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return InvokerRequests.share(mvc, sender.sessionJwt(), key, body);
			}

		},

		SHARE_OF_A_GLOBAL_VARIABLE(GlobalVariableRequests.COLLECTION, "global-variable-not-found") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return makeSecretVariable(mvc, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body) {
				return GlobalVariableRequests.share(mvc, sender.sessionJwt(), key, body);
			}

		};

		private final String collection;

		private final String notFound;

		Change(String collection, String notFound) {
			this.collection = collection;
			this.notFound = notFound;
		}

		abstract String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner);

		/// The body of a valid change, so that only the sender is the cause of a refusal.
		String bodyFor(MockMvcTester mvc, LoggedInUser owner, String key) {
			return InvokerRequests.shareWithEveryoneBody("view");
		}

		abstract MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String key, String ifMatch, String body);

		boolean isShare() {
			return name().startsWith("SHARE_");
		}

		private static String makeWorkflow(MockMvcTester mvc, LoggedInUser owner) {
			return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
					WorkflowFixture.withRequestBody("Sync tickets", "\"No reference\"")));
		}

		/// Everyone can read the invoker, because a change of the values also needs access to it.
		private static String makeConnector(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
			String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
			setEntries(mongo, "invokers", invokerKey, everyoneEntry("view"));
			return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
				.body("Desk Prod", invokerKey, Map.of("url", "https://desk.example.org", "apiKey", aSecret()))
				.toString()));
		}

		private static String makeSecretVariable(MockMvcTester mvc, LoggedInUser owner) {
			return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
					GlobalVariableRequests
						.secretBody(GlobalVariableRequests.aName(), aSecret(), "https://chat.example.com")
						.toString()));
		}

		private static String aSecret() {
			return "Key-" + UUID.randomUUID();
		}

	}

}
