package io.opencelium.core.authz;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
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

import io.opencelium.core.authz.LockedSenderChangeIntegrationTest.Change;
import io.opencelium.core.authz.LockedSenderChangeIntegrationTest.Sender;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.IconRequests;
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
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// A lock does not end a session JWT, and nobody can undo a delete. So core reads the sender from the database for each
/// delete of a workflow, a connector, an invoker and a global variable, and for each change of an icon. A locked sender
/// gets 403 and `access-denied`, also as the owner, and core deletes and keeps nothing.
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class LockedSenderDeleteIntegrationTest {

	private static final String LOCK = "{\"locked\": true}";

	private static final String UNLOCK = "{\"locked\": false}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String ICONS = "icons";

	private static final byte[] FIRST_ICON = ImageFiles.png(40, 20);

	private static final byte[] NEW_ICON = ImageFiles.png(30, 60);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LockedSenderDeleteIntegrationTest.class, () -> dataDir);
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
	@MethodSource("actionsAndSenders")
	void requestGivesAccessDeniedAndChangesNothingWhenTheSenderIsLocked(Action action, Sender by) {
		LoggedInUser owner = aMember();
		String key = action.make(mvc, mongo, owner);
		LoggedInUser sender = senderOf(action, by, owner, key);
		Kept before = keptOf(action, key);
		change(sender, LOCK);

		MvcTestResult whileLocked = action.send(mvc, sender, key);

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(action, key)).as("the resource, its icon and the secrets").isEqualTo(before);
		change(sender, UNLOCK);
		assertThat(action.send(mvc, sender, key)).as("the request after the unlock").hasStatus2xxSuccessful();
		assertThat(keptOf(action, key)).as("the resource, its icon and the secrets after the unlock")
			.isNotEqualTo(before);
	}

	static Stream<Arguments> actionsAndSenders() {
		return Stream.of(Action.values())
			.flatMap(action -> Stream.of(Sender.values()).map(sender -> arguments(action, sender)));
	}

	@ParameterizedTest(name = "{0} by {1}")
	@MethodSource("actionsWithABodyAndSenders")
	void requestGivesAccessDeniedAndChangesNothingWhenTheSenderIsLockedWhileTheBodyArrives(Action action, Sender by) {
		LoggedInUser owner = aMember();
		String key = action.make(mvc, mongo, owner);
		LoggedInUser sender = senderOf(action, by, owner, key);
		Kept before = keptOf(action, key);
		body.set(() -> change(sender, LOCK));

		MvcTestResult response = action.send(mvc, sender, key);

		assertThat(body.isWaiting()).as("the lock still waits for the body").isFalse();
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(action, key)).as("the resource, its icon and the secrets").isEqualTo(before);
	}

	static Stream<Arguments> actionsWithABodyAndSenders() {
		return actionsAndSenders().filter(arguments -> ((Action) arguments.get()[0]).hasABody());
	}

	/// A 403 would show a locked sender that the key exists.
	@ParameterizedTest
	@EnumSource
	void requestGivesTheErrorOfAnUnknownKeyWhenTheLockedSenderHasNoAccess(Action action) {
		LoggedInUser owner = aMember();
		String key = action.make(mvc, mongo, owner);
		LoggedInUser stranger = aMember();
		change(stranger, LOCK);

		LoginRequests.assertProblem(action.send(mvc, stranger, key), HttpStatus.NOT_FOUND, action.notFound);
	}

	/// The ACL entry for everyone stays after the delete of 1 OpenCelium user.
	@ParameterizedTest
	@EnumSource
	void requestGivesStatus401WithoutABodyAndChangesNothingWhenTheSenderWasDeletedAndTheEntryIsForEveryone(
			Action action) {
		LoggedInUser owner = aMember();
		String key = action.make(mvc, mongo, owner);
		setEntries(action, key, everyoneEntry("delete"));
		LoggedInUser sender = aMember();
		Kept before = keptOf(action, key);
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender.userId()))
			.as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult response = action.send(mvc, sender, key);

		assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(response).bodyText().isEmpty();
		assertThat(keptOf(action, key)).as("the resource, its icon and the secrets").isEqualTo(before);
	}

	/// The answer to a level that is too low comes first, so a deleted sender with `view` gets no 401.
	@ParameterizedTest
	@EnumSource
	void requestGivesAccessDeniedWhenTheSenderWasDeletedAndTheEntryForEveryoneIsTooLow(Action action) {
		LoggedInUser owner = aMember();
		String key = action.make(mvc, mongo, owner);
		setEntries(action, key, everyoneEntry("view"));
		LoggedInUser sender = aMember();
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender.userId()))
			.as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);

		LoginRequests.assertProblem(action.send(mvc, sender, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	/// The session JWT of the sender keeps the role `ADMIN`, and the sender has no ACL entry.
	@ParameterizedTest(name = "{0} after {1}")
	@MethodSource("actionsAndChangesOfAnAdmin")
	void requestGivesAccessDeniedAndChangesNothingWhenOnlyTheSessionJwtMakesTheSenderATenantAdmin(Action action,
			String changeOfTheAdmin) {
		LoggedInUser owner = aMember();
		String key = action.make(mvc, mongo, owner);
		LoggedInUser admin = anAdmin();
		Kept before = keptOf(action, key);
		change(admin, changeOfTheAdmin);

		MvcTestResult response = action.send(mvc, admin, key);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(action, key)).as("the resource, its icon and the secrets").isEqualTo(before);
	}

	static Stream<Arguments> actionsAndChangesOfAnAdmin() {
		return Stream.of(Action.values())
			.flatMap(action -> Stream.of(LOCK, NO_ADMIN_ROLE).map(ofTheAdmin -> arguments(action, ofTheAdmin)));
	}

	/// The access level of an owner comes from no role.
	@ParameterizedTest
	@EnumSource
	void requestPassesWhenTheOwnerLostOnlyTheRoleAdmin(Action action) {
		LoggedInUser owner = anAdmin();
		String key = action.make(mvc, mongo, owner);
		change(owner, NO_ADMIN_ROLE);

		assertThat(action.send(mvc, owner, key)).as("the request of the owner").hasStatus2xxSuccessful();
	}

	/// The sender owns 1 resource of the list, and only the removed role gave the access to the other one.
	@ParameterizedTest(name = "{0}, the own one first: {1}")
	@MethodSource("listsAndOrders")
	void listDeleteGivesAccessDeniedAndDeletesNothingWhenAFormerTenantAdminOwnsOnlyOneResourceOfTheList(Action list,
			boolean ownFirst) {
		LoggedInUser formerAdmin = anAdmin();
		String own = list.make(mvc, mongo, formerAdmin);
		String other = list.make(mvc, mongo, aMember());
		Kept ownBefore = keptOf(list, own);
		Kept otherBefore = keptOf(list, other);
		change(formerAdmin, NO_ADMIN_ROLE);

		MvcTestResult response = ownFirst ? list.send(mvc, formerAdmin, own, other)
				: list.send(mvc, formerAdmin, other, own);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keptOf(list, own)).as("the own resource").isEqualTo(ownBefore);
		assertThat(keptOf(list, other)).as("the other resource").isEqualTo(otherBefore);
	}

	static Stream<Arguments> listsAndOrders() {
		return Stream.of(Action.CONNECTOR_LIST, Action.INVOKER_LIST)
			.flatMap(list -> Stream.of(arguments(list, true), arguments(list, false)));
	}

	/// The error of a resource in use would tell a locked sender about the resources of others.
	@Test
	void deleteGivesAccessDeniedBeforeTheErrorOfAnInvokerInUseWhenTheSenderIsLocked() {
		LoggedInUser owner = aMember();
		String key = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, key, "Desk Prod");
		change(owner, LOCK);

		LoginRequests.assertProblem(InvokerRequests.delete(mvc, owner.sessionJwt(), key), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
		LoginRequests.assertProblem(InvokerRequests.deleteList(mvc, owner.sessionJwt(), key), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
	}

	@Test
	void deleteGivesAccessDeniedBeforeTheErrorOfAGlobalVariableInUseWhenTheSenderIsLocked() {
		LoggedInUser owner = aMember();
		String name = GlobalVariableRequests.aName();
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"No secret\"").toString()));
		assertThat(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody("Sync tickets", "\"{#global." + name + "}\"")))
			.as("the make of the workflow").hasStatus(HttpStatus.CREATED);
		change(owner, LOCK);

		LoginRequests.assertProblem(GlobalVariableRequests.delete(mvc, owner.sessionJwt(), key), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
	}

	/// The delete is the only way to remove a connector with such an entry.
	@Test
	void deletePassesWhenAStoredAclEntryOfTheConnectorIsUnreadable() {
		LoggedInUser owner = aMember();
		String key = Action.CONNECTOR.make(mvc, mongo, owner);
		setEntries(Action.CONNECTOR, key, new Document("kind", "damaged").append("level", "view"));

		assertThat(Action.CONNECTOR.send(mvc, owner, key)).as("the delete").hasStatus(HttpStatus.NO_CONTENT);

		assertThat(keptOf(Action.CONNECTOR, key).resource()).as("the stored connector").isNull();
	}

	/// Each OpenCelium user of the tenant sees this icon, also after the lock.
	@Test
	void changeOfTheOwnIconGivesAccessDeniedAndKeepsTheIconWhenTheSenderIsLocked() {
		LoggedInUser user = aMember();
		IconRequests.setMyIcon(mvc, user.sessionJwt(), FIRST_ICON);
		Document before = iconOf(IconRequests.USERS, user.userId());
		change(user, LOCK);

		LoginRequests.assertProblem(
				IconRequests.putPng(mvc, user.sessionJwt(), IconRequests.USERS, IconRequests.ME, NEW_ICON),
				HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(
				IconRequests.delete(mvc, user.sessionJwt(), IconRequests.USERS, IconRequests.ME),
				HttpStatus.FORBIDDEN, ACCESS_DENIED);

		assertThat(iconOf(IconRequests.USERS, user.userId())).as("the stored icon").isNotNull().isEqualTo(before);
	}

	@ParameterizedTest(name = "locked: {0}")
	@ValueSource(booleans = { true, false })
	void setOfTheOwnIconKeepsTheOldIconWhenTheSenderIsLockedOrDeletedWhileTheBodyArrives(boolean locked) {
		LoggedInUser user = aMember();
		IconRequests.setMyIcon(mvc, user.sessionJwt(), FIRST_ICON);
		Document before = iconOf(IconRequests.USERS, user.userId());
		body.set(() -> {
			if (locked) {
				change(user, LOCK);
			}
			else {
				assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
					.hasStatus(HttpStatus.NO_CONTENT);
			}
		});

		MvcTestResult response = IconRequests.putPng(mvc, user.sessionJwt(), IconRequests.USERS, IconRequests.ME,
				NEW_ICON);

		assertThat(response).hasStatus(locked ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED);
		assertThat(iconOf(IconRequests.USERS, user.userId())).as("the stored icon")
			.isEqualTo(locked ? before : null);
	}

	private LoggedInUser senderOf(Action action, Sender by, LoggedInUser owner, String key) {
		if (by == Sender.OWNER) {
			return owner;
		}
		LoggedInUser sender = aMember();
		setEntries(action, key, userEntry(sender, action.level));
		return sender;
	}

	private void setEntries(Action action, String key, Document... entries) {
		assertThat(mongo.getCollection(action.collection)
			.updateOne(new Document("_id", key), new Document("$set", new Document("acl", List.of(entries))))
			.getMatchedCount()).as("the resource that gets the ACL entries").isEqualTo(1L);
	}

	private Kept keptOf(Action action, String key) {
		Set<String> secretIds = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(secretIds::add);
		return new Kept(mongo.getCollection(action.collection).find(new Document("_id", key)).first(),
				iconOf(IconRequests.INVOKERS, key), secretIds);
	}

	private Document iconOf(String kind, String id) {
		return mongo.getCollection(ICONS).find(new Document("_id", kind + ":" + id)).first();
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

	/// `resource` and `icon` are `null` when the database holds none.
	private record Kept(Document resource, Document icon, Set<String> secretIds) {

	}

	/// The level is the lowest one that permits the request.
	enum Action {

		WORKFLOW(StoredWorkflows.COLLECTION, "workflow-not-found", "delete") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return Change.WORKFLOW.make(mvc, mongo, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return WorkflowRequests.delete(mvc, sender.sessionJwt(), keys[0]);
			}

		},

		CONNECTOR("connectors", "connector-not-found", "delete") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return Change.CONNECTOR_VALUES.make(mvc, mongo, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return ConnectorRequests.delete(mvc, sender.sessionJwt(), keys[0]);
			}

		},

		CONNECTOR_LIST("connectors", "connector-not-found", "delete") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return Change.CONNECTOR_VALUES.make(mvc, mongo, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return ConnectorRequests.deleteList(mvc, sender.sessionJwt(), keys);
			}

		},

		INVOKER("invokers", "invoker-not-found", "delete") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return InvokerRequests.delete(mvc, sender.sessionJwt(), keys[0]);
			}

		},

		INVOKER_LIST("invokers", "invoker-not-found", "delete") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return InvokerRequests.deleteList(mvc, sender.sessionJwt(), keys);
			}

		},

		GLOBAL_VARIABLE(GlobalVariableRequests.COLLECTION, "global-variable-not-found", "delete") {

			@Override
			String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
				return Change.GLOBAL_VARIABLE.make(mvc, mongo, owner);
			}

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return GlobalVariableRequests.delete(mvc, sender.sessionJwt(), keys[0]);
			}

		},

		SET_OF_AN_INVOKER_ICON("invokers", "icon-not-found", "edit") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return IconRequests.putPng(mvc, sender.sessionJwt(), IconRequests.INVOKERS, keys[0], NEW_ICON);
			}

		},

		REMOVAL_OF_AN_INVOKER_ICON("invokers", "icon-not-found", "edit") {

			@Override
			MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys) {
				return IconRequests.delete(mvc, sender.sessionJwt(), IconRequests.INVOKERS, keys[0]);
			}

		};

		private static final Set<String> WITH_A_BODY = Set.of("CONNECTOR_LIST", "INVOKER_LIST",
				"SET_OF_AN_INVOKER_ICON");

		private final String collection;

		private final String notFound;

		private final String level;

		Action(String collection, String notFound, String level) {
			this.collection = collection;
			this.notFound = notFound;
			this.level = level;
		}

		/// An invoker with an icon. The other resources make their own one.
		String make(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner) {
			String key = InvokerChanges.uploadExample(mvc, owner);
			IconRequests.setInvokerIcon(mvc, owner.sessionJwt(), key, FIRST_ICON);
			return key;
		}

		abstract MvcTestResult send(MockMvcTester mvc, LoggedInUser sender, String... keys);

		boolean hasABody() {
			return WITH_A_BODY.contains(name());
		}

	}

}
