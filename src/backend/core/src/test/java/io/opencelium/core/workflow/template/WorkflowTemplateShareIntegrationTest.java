package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowTemplateShareIntegrationTest {

	private static final String NOT_FOUND = "workflow-template-not-found";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NAME = "Tickets to CMDB";

	private static final String NEW_NAME = "{\"name\": \"Tickets Berlin\"}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateShareIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	TokenSignature signature;

	/// A workflow template with an ACL entry for everyone is also in the list of a user of another test.
	@BeforeEach
	void removeEachWorkflowTemplate() {
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteMany(new Document());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit", "delete", "admin" })
	void shareGivesTheOwnerAndTheEntryWhenTheOwnerSharesWithAUser(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);

		MvcTestResult share = share(owner, key, ben, level);

		assertAccess(share, owner, entry(ben, level));
		assertAccess(readAccess(owner, key), owner, entry(ben, level));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "edit", "delete" })
	void shareWithEveryoneGivesTheReadToALaterUserUntilNoneWhenTheOwnerShares(String level) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);

		MvcTestResult share = shareWithEveryone(owner, key, level);

		assertAccess(share, owner, Map.of("everyone", true, "level", level));
		LoggedInUser later = aMember();
		assertThat(read(later, key)).as("the read of a user that core adds after the share").hasStatusOk();
		assertAccess(shareWithEveryone(owner, key, "none"), owner);
		LoginRequests.assertProblem(read(later, key), HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	@ParameterizedTest(name = "for everyone: {0}")
	@ValueSource(booleans = { false, true })
	void useGivesANewWorkflowOfTheSenderAndKeepsTheWorkflowTemplateWhenTheEntryIsView(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME,
				WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		assertThat(everyone ? shareWithEveryone(owner, key, "view") : share(owner, key, ben, "view")).as("the share")
			.hasStatusOk();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, ben);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult use = use(ben, key, Map.of("connector_1", connector));

		String workflow = WorkflowRequests.keyOf(use);
		assertThat(WorkflowRequests.fieldsOf(use)).containsEntry("owner", usernameOf(ben))
			.containsEntry("access", "admin")
			.containsEntry("draft", draftOf(WorkflowFixture.withEachNodeType(connector)));
		assertThat(StoredWorkflows.countOf(mongo, ben)).as("the workflows of the sender").isEqualTo(1);
		LoginRequests.assertProblem(WorkflowRequests.read(mvc, owner.sessionJwt(), workflow), HttpStatus.NOT_FOUND,
				"workflow-not-found");
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	/// The sender has `admin` on the workflow template, so a lower access level can give no more.
	@Test
	void useIsRefusedAndEachOtherResourceStaysHiddenWhenTheSenderHasAnEntryOnlyOnTheWorkflowTemplate() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Desk Prod");
		String name = GlobalVariableRequests.aName();
		String variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString()));
		String key = makeTemplate(owner, NAME, withAGlobalVariable(connector, name));
		assertShared(owner, key, ben, "admin");

		MvcTestResult withTheConnectorOfTheOwner = use(ben, key, Map.of("connector_1", connector));
		MvcTestResult withAnOwnConnector = use(ben, key,
				Map.of("connector_1", ConnectorRequests.makeWithANewInvoker(mvc, ben)));

		LoginRequests.assertProblem(withTheConnectorOfTheOwner, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(entriesOf(withTheConnectorOfTheOwner, "errors"))
			.extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("/connectors/connector_1", "connector-not-usable"));
		LoginRequests.assertProblem(withAnOwnConnector, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(entriesOf(withAnOwnConnector, "errors"))
			.extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("/draft/nodes/request_1/request/body/limit", "global-variable-not-usable"));
		assertThat(StoredWorkflows.countOf(mongo, ben)).as("the workflows of the sender").isZero();
		LoginRequests.assertProblem(ConnectorRequests.read(mvc, ben.sessionJwt(), connector), HttpStatus.NOT_FOUND,
				"connector-not-found");
		LoginRequests.assertProblem(InvokerRequests.read(mvc, ben.sessionJwt(), invoker), HttpStatus.NOT_FOUND,
				"invoker-not-found");
		LoginRequests.assertProblem(GlobalVariableRequests.read(mvc, ben.sessionJwt(), variable), HttpStatus.NOT_FOUND,
				"global-variable-not-found");
	}

	@Test
	void useGivesAccessDeniedAndTheReadAndTheChangeSucceedWhenTheSenderHasAnEntryAndNoRole() {
		LoggedInUser owner = aMember();
		LoggedInUser withoutARole = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, withoutARole, "edit");

		LoginRequests.assertProblem(use(withoutARole, key, Map.of()), HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(StoredWorkflows.countOf(mongo, withoutARole)).as("the workflows of the sender").isZero();
		assertThat(read(withoutARole, key)).as("the read").hasStatusOk();
		assertThat(change(withoutARole, key, FIRST_ETAG, NEW_NAME)).as("the change").hasStatusOk();
	}

	/// The change of the owner gives the revision number 2, so 1 is an old one.
	@Test
	void changeEachDeleteAndEachAccessRequestGiveAccessDeniedAndChangeNothingWhenTheEntryIsView() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);
		assertThat(change(owner, key, FIRST_ETAG, NEW_NAME)).as("the change of the owner").hasStatusOk();
		assertShared(owner, key, ben, "view");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		for (String ifMatch : new String[] { SECOND_ETAG, FIRST_ETAG, null }) {
			assertAccessDenied("the change with If-Match " + ifMatch,
					change(ben, key, ifMatch, "{\"name\": \"Tickets Hamburg\"}"));
		}
		assertAccessDenied("the delete", WorkflowTemplateRequests.delete(mvc, ben.sessionJwt(), key));
		assertAccessDenied("the delete of a list", WorkflowTemplateRequests.deleteList(mvc, ben.sessionJwt(), key));
		assertAccessDenied("the share with another user", share(ben, key, aMember(), "view"));
		assertAccessDenied("the share with the sender", share(ben, key, ben, "admin"));
		assertAccessDenied("the read of the access", readAccess(ben, key));
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "edit", "delete" })
	void eachAccessRequestGivesAccessDeniedAndChangesNothingUntilTheEntryOfTheSenderIsAdmin(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, level);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		assertAccessDenied("the share with another user", share(ben, key, carl, "view"));
		assertAccessDenied("the share with the sender", share(ben, key, ben, "admin"));
		assertAccessDenied("the read of the access", readAccess(ben, key));

		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		assertShared(owner, key, ben, "admin");
		assertAccess(share(ben, key, carl, "view"), owner, entry(ben, "admin"), entry(carl, "view"));
	}

	@Test
	void changeGivesTheNewNameAndKeepsTheOwnerAndTheEntriesWhenTheEntryIsEdit() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, "edit");
		assertShared(owner, key, aMember(), "view");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult change = change(ben, key, FIRST_ETAG, NEW_NAME);

		assertThat(change).hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
			.containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change)).containsEntry("name", "Tickets Berlin")
			.containsEntry("owner", usernameOf(owner))
			.containsEntry("access", "edit");
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
			.isEqualTo(new Document(before).append("name", "Tickets Berlin")
				.append("nameKey", "tickets berlin")
				.append("revision", 2L));
	}

	@Test
	void changeComparesTheNamesOfTheOwnerAndNotOfTheSenderWhenTheEntryIsEdit() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		makeTemplate(owner, "Tickets Berlin");
		makeTemplate(ben, "Tickets Hamburg");
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, "edit");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult toANameOfTheOwner = change(ben, key, FIRST_ETAG, "{\"name\": \"TICKETS Berlin\"}");

		LoginRequests.assertProblem(toANameOfTheOwner, HttpStatus.CONFLICT, "workflow-template-name-in-use");
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		assertThat(change(ben, key, FIRST_ETAG, "{\"name\": \"Tickets Hamburg\"}")).as("the name of the sender")
			.hasStatusOk();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "view, FORBIDDEN, access-denied", "none, NOT_FOUND, workflow-template-not-found" })
	void changeIsRefusedAndKeepsNothingWhenTheOwnerLowersTheEntryDirectlyBeforeTheWrite(String level,
			HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, "edit");
		AtomicBoolean done = OtherWrite.beforeTheChange(documents, WorkflowTemplateDocument.class,
				() -> assertShared(owner, key, ben, level));

		MvcTestResult change = change(ben, key, FIRST_ETAG, NEW_NAME);

		LoginRequests.assertProblem(change, status, code);
		assertThat(done).as("the lower access level came").isTrue();
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
			.containsEntry("name", NAME)
			.containsEntry("revision", 1L);
	}

	@Test
	void eachRequestGivesNotFoundAndTheListIsEmptyWhenAUserWithAnAdminEntrySetsTheEntryToNone() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, "admin");
		assertShared(owner, key, carl, "admin");
		assertThat(read(carl, key)).as("the read before the removal").hasStatusOk();

		MvcTestResult removal = share(ben, key, carl, "none");

		assertAccess(removal, owner, entry(ben, "admin"));
		for (MvcTestResult response : List.of(read(carl, key),
				WorkflowTemplateRequests.downloadFile(mvc, carl.sessionJwt(), key), use(carl, key, Map.of()),
				change(carl, key, FIRST_ETAG, NEW_NAME), change(carl, key, null, NEW_NAME),
				WorkflowTemplateRequests.delete(mvc, carl.sessionJwt(), key),
				WorkflowTemplateRequests.deleteList(mvc, carl.sessionJwt(), key), share(carl, key, carl, "view"),
				readAccess(carl, key))) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		assertThat(WorkflowRequests.entriesOf(WorkflowTemplateRequests.list(mvc, carl.sessionJwt())))
			.as("the list of the user without an entry")
			.isEmpty();
	}

	/// The owner deletes the workflow template before the second requests, so that the responses for 1 key can be
	/// equal.
	@Test
	void eachAccessRequestGivesTheResponseOfAnUnknownKeyWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, aMember(), "admin");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		List<MvcTestResult> withoutAccess = accessRequestsOf(other, key);

		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		assertThat(WorkflowTemplateRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);
		List<MvcTestResult> ofAnUnknownKey = accessRequestsOf(other, key);
		for (MvcTestResult response : withoutAccess) {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		assertThat(withoutAccess).extracting(LoginRequests::bodyOf)
			.as("the bodies")
			.isEqualTo(ofAnUnknownKey.stream().map(LoginRequests::bodyOf).toList());
	}

	/// The first share names the OpenCelium user by its email. The repeated share asks for the state that core has.
	@Test
	void shareWrites1InfoLineWithTheKeyTheLevelAndTheUsernamesOnlyWhenItChangesAnEntry(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String email = "mail" + randomHex() + "@example.com";
		UserDocument ben = UserFixture.aUserWithoutPassword("user" + randomHex())
			.withEmail(email)
			.storeIn(tenantRunner, documents);
		String key = makeTemplate(owner, NAME);
		Map<String, String> bodies = new LinkedHashMap<>();
		bodies.put("edit", InvokerRequests.shareBody(email, "edit"));
		bodies.put("view", InvokerRequests.shareWithEveryoneBody("view"));
		bodies.put("none", InvokerRequests.shareBody(ben.username(), "none"));

		Map<String, List<String>> lines = new LinkedHashMap<>();
		bodies.forEach((level, body) -> lines.put(level, linesOfTheShare(output, owner, key, body)));
		List<String> ofTheRepeat = linesOfTheShare(output, owner, key, bodies.get("none"));

		assertThat(lines).allSatisfy((level, ofTheShare) -> assertThat(ofTheShare)
			.as("the log lines of the share with the level %s", level)
			.singleElement()
			.satisfies(line -> assertThat(line)
				.contains(" INFO ", usernameOf(owner), "view".equals(level) ? "everyone" : ben.username())
				.containsPattern("\\bworkflow template\\b")
				.containsPattern("\\b" + level + "\\b")
				.doesNotContain(owner.userId(), ben.id(), email, NAME)));
		assertThat(ofTheRepeat).as("the log lines of the share that changes nothing").isEmpty();
	}

	/// `OWNER` and `BEN` stand for the usernames.
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedShares")
	void shareGivesStatus400AndChangesNothingWhenCoreRefusesTheEntry(String request, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, "admin");
		Document before = WorkflowTemplateRequests.stored(mongo, key);
		String body = request.replace("OWNER", usernameOf(owner)).replace("BEN", usernameOf(ben));

		for (LoggedInUser sender : List.of(owner, ben)) {
			LoginRequests.assertProblem(WorkflowTemplateRequests.share(mvc, sender.sessionJwt(), key, body),
					HttpStatus.BAD_REQUEST, code);
		}
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	static Stream<Arguments> refusedShares() {
		return Stream.of(arguments("{\"user\": \"BEN\", \"level\": \"execute\"}", "invalid-access-request"),
				arguments("{\"everyone\": true, \"level\": \"execute\"}", "invalid-access-request"),
				arguments("{\"everyone\": true, \"level\": \"admin\"}", "invalid-access-request"),
				arguments("{\"user\": \"OWNER\", \"level\": \"edit\"}", "owner-access-entry"),
				arguments("{\"user\": \"OWNER\", \"level\": \"none\"}", "owner-access-entry"),
				arguments("{\"user\": \"nobody@example.com\", \"level\": \"view\"}", "unknown-user"));
	}

	@Test
	void shareKeepsTheRevisionNumberAndEachOtherFieldWhenItSetsChangesAndRemovesAnEntry() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		for (String level : List.of("edit", "view", "none")) {
			assertShared(owner, key, ben, level);

			assertThat(read(owner, key).getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
				.containsExactly(FIRST_ETAG);
			List<Document> entries = level.equals("none") ? List.of() : List.of(userEntry(ben, level));
			assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
				.isEqualTo(new Document(before).append("acl", entries));
		}
	}

	@Test
	void shareGivesTheReadWithTheWarningWhenTheWorkflowTemplateHasATypedCredential() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME, WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Api-Key": "%s" } } }
				""".formatted("Typed-" + UUID.randomUUID())));

		MvcTestResult share = share(owner, key, ben, "view");

		assertAccess(share, owner, entry(ben, "view"));
		assertThat(entriesOf(read(ben, key), "warnings"))
			.extracting(warning -> warning.get("alias"), warning -> warning.get("path"),
					warning -> warning.get("code"))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/request/header/X-Api-Key",
					"possible-credential"));
	}

	@Test
	void shareSetsTheEntryAndKeepsTheOwnerWhenTheTenantAdminShares() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);

		MvcTestResult share = share(admin, key, ben, "edit");

		assertAccess(share, owner, entry(ben, "edit"));
		assertAccess(readAccess(admin, key), owner, entry(ben, "edit"));
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
			.containsEntry("owner", owner.userId());
	}

	@Test
	void eachAccessRequestGivesNotFoundAndChangesNothingWhenOnlyTheSessionJwtMakesTheSenderATenantAdmin() {
		String key = makeTemplate(aMember(), NAME);
		LoggedInUser formerAdmin = anAdmin();
		UserRequests.changeAsTheDefaultAdmin(mvc, formerAdmin, "{\"roles\": [\"MEMBER\"]}");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult share = share(formerAdmin, key, formerAdmin, "admin");

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(readAccess(formerAdmin, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	/// The self-host mode has only 1 tenant, so the test moves the stored workflow template to another one.
	@Test
	void eachAccessRequestGivesNotFoundAndChangesNothingWhenTheWorkflowTemplateBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, NAME);
		WorkflowTemplateRequests.setField(mongo, key, "tenantId", "another-tenant");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		for (LoggedInUser sender : List.of(owner, anAdmin())) {
			LoginRequests.assertProblem(readAccess(sender, key), HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(share(sender, key, aMember(), "view"), HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@Test
	void eachAccessRequestNeedsASessionJwtAndNoRoleWhenTheOwnerSends() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		String key = makeTemplate(owner, NAME);
		LoggedInUser withoutARole = new LoggedInUser(owner.userId(),
				SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of()));

		MvcTestResult withoutASession = mvc.put()
			.uri(WorkflowTemplateRequests.ACCESS_PATH, key)
			.contentType(MediaType.APPLICATION_JSON)
			.content(InvokerRequests.shareBody(usernameOf(ben), "view"))
			.exchange();

		assertThat(withoutASession).as("the share without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertAccess(readAccess(withoutARole, key), owner);
		assertAccess(share(withoutARole, key, ben, "view"), owner, entry(ben, "view"));
	}

	@Test
	void shareKeepsTheEntryOfAnotherShareWhenThatCameDirectlyBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = makeTemplate(owner, NAME);
		AtomicBoolean done = OtherWrite.beforeTheChange(documents, WorkflowTemplateDocument.class,
				() -> assertShared(admin, key, carl, "edit"));

		MvcTestResult share = share(owner, key, ben, "view");

		assertAccess(share, owner, entry(ben, "view"), entry(carl, "edit"));
		assertThat(done).as("the other share came").isTrue();
		assertAccess(readAccess(owner, key), owner, entry(ben, "view"), entry(carl, "edit"));
	}

	@Test
	void shareGivesAccessDeniedAndKeepsNothingWhenTheOwnerLowersTheEntryOfTheSenderDirectlyBeforeTheWrite() {
		LoggedInUser owner = aMember();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = makeTemplate(owner, NAME);
		assertShared(owner, key, ben, "admin");
		AtomicBoolean done = OtherWrite.beforeTheChange(documents, WorkflowTemplateDocument.class,
				() -> assertShared(owner, key, ben, "delete"));

		MvcTestResult share = share(ben, key, carl, "admin");

		assertAccessDenied("the share", share);
		assertThat(done).as("the lower access level came").isTrue();
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
			.containsEntry("acl", List.of(userEntry(ben, "delete")));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String usernameOf(LoggedInUser user) {
		return LoginRequests.usernameOf(mongo, user);
	}

	private String makeTemplate(LoggedInUser owner, String name) {
		return WorkflowTemplateRequests.makeWithName(mvc, owner, name);
	}

	private String makeTemplate(LoggedInUser owner, String name, ObjectNode workflow) {
		String workflowKey = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
		return WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflowKey).toString()));
	}

	private static ObjectNode withAGlobalVariable(String connector, String name) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector));
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "limit": "{#global.%s}" } } }
				""".formatted(name));
		return WorkflowFixture.withNodes(nodes);
	}

	private MvcTestResult read(LoggedInUser reader, String key) {
		return WorkflowTemplateRequests.read(mvc, reader.sessionJwt(), key);
	}

	private MvcTestResult change(LoggedInUser sender, String key, @Nullable String ifMatch, String body) {
		return WorkflowTemplateRequests.change(mvc, sender.sessionJwt(), key, ifMatch, body);
	}

	private MvcTestResult use(LoggedInUser sender, String key, Map<String, String> connectors) {
		return WorkflowTemplateRequests.use(mvc, sender.sessionJwt(), key,
				WorkflowTemplateRequests.useBody("Tickets Berlin", connectors).toString());
	}

	private MvcTestResult readAccess(LoggedInUser sender, String key) {
		return WorkflowTemplateRequests.readAccess(mvc, sender.sessionJwt(), key);
	}

	private MvcTestResult share(LoggedInUser sender, String key, LoggedInUser user, String level) {
		return WorkflowTemplateRequests.share(mvc, sender.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level));
	}

	private MvcTestResult shareWithEveryone(LoggedInUser sender, String key, String level) {
		return WorkflowTemplateRequests.share(mvc, sender.sessionJwt(), key,
				InvokerRequests.shareWithEveryoneBody(level));
	}

	private void assertShared(LoggedInUser sender, String key, LoggedInUser user, String level) {
		WorkflowTemplateRequests.shareWith(mvc, mongo, sender, user, level, key);
	}

	/// The last 2 shares get 400 when the sender has access.
	private List<MvcTestResult> accessRequestsOf(LoggedInUser sender, String key) {
		return List.of(readAccess(sender, key), share(sender, key, sender, "admin"),
				share(sender, key, sender, "execute"),
				WorkflowTemplateRequests.share(mvc, sender.sessionJwt(), key, "no JSON"));
	}

	private List<String> linesOfTheShare(CapturedOutput output, LoggedInUser sender, String key, String body) {
		int mark = output.getAll().length();
		assertThat(WorkflowTemplateRequests.share(mvc, sender.sessionJwt(), key, body)).as("the share %s", body)
			.hasStatusOk();
		return output.getAll().substring(mark).lines().filter(line -> line.contains(key)).toList();
	}

	private Map<String, Object> entry(LoggedInUser user, String level) {
		return Map.of("user", usernameOf(user), "level", level);
	}

	private void assertAccess(MvcTestResult response, LoggedInUser owner, Map<?, ?>... entries) {
		assertThat(response).as("the owner and the ACL entries")
			.hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		Map<String, Object> access = WorkflowRequests.fieldsOf(response);
		assertThat(access).containsOnlyKeys("owner", "entries").containsEntry("owner", usernameOf(owner));
		assertThat(access.get("entries")).as("the ACL entries")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsExactlyInAnyOrder((Object[]) entries);
	}

	private static void assertAccessDenied(String request, MvcTestResult response) {
		assertThat(response).as(request).hasStatus(HttpStatus.FORBIDDEN);
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	private static List<Map<String, Object>> entriesOf(MvcTestResult response, String field) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$." + field);
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

}
