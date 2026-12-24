package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.mongodb.client.MongoDatabase;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The read and the list of a workflow by an OpenCelium user who is not its owner. An ACL entry for the OpenCelium user
 * or for each OpenCelium user of the tenant gives the read and an entry in the list, at each access level. For 2 ACL
 * entries, the higher access level applies.
 * <ul>
 * <li>The read form and each list entry have the access level of the sender in {@code access}, in lower case. The owner
 * and the tenant admin have {@code admin}. The make, {@code PUT} and the check ignore the field in a body.</li>
 * <li>A read does not read the stored sender. A tenant admin that was deleted or lost the role {@code ADMIN} after its
 * login thus reads each workflow of the tenant until its session JWT expires.</li>
 * <li>The read shows each value of each node, with the connector key and the name of a global variable. It gives no
 * access level on the connector and on the global variable, so the reader gets a warning at each such node.</li>
 * <li>The list has the own and the shared workflows in 1 order. With {@code all=true}, the tenant admin gets each
 * workflow of the tenant. An index on the ACL entries keeps the number of the workflows that the database reads for a
 * list small.</li>
 * <li>Without an access level, the read gives 404 and {@code workflow-not-found}, the same response as for a workflow
 * key that no workflow has. A workflow of another tenant does not exist, also with an ACL entry.</li>
 * </ul>
 * The tests write the ACL entries of a workflow directly into its document. The OpenCelium users have the role
 * {@code MEMBER}, if a test does not say that they are tenant admins.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedWorkflowReadIntegrationTest {

	private static final String NOT_FOUND = "workflow-not-found";

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedWorkflowReadIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each test starts without a workflow: an ACL entry for everyone shows in the list of each test. */
	@BeforeEach
	void removeEachWorkflow() {
		mongo.getCollection(StoredWorkflows.COLLECTION).deleteMany(new Document());
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@MethodSource("entries")
	void readGivesTheReadFormWithTheLevelOfTheSenderWhenAnEntryGivesTheLevel(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		ObjectNode workflow = named("Sync tickets").put("description", "Makes a CI for each open ticket.");
		String key = make(owner, workflow);
		setEntries(key, everyone ? everyoneEntry(level) : userEntry(reader, level));

		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(FIRST_ETAG);
		assertThat(WorkflowRequests.fieldsOf(read))
			.containsOnlyKeys("key", "name", "description", "owner", "access", "settings", "appliedSettings", "draft",
					"warnings")
			.containsEntry("key", key)
			.containsEntry("name", "Sync tickets")
			.containsEntry("description", "Makes a CI for each open ticket.")
			.containsEntry("owner", usernameOf(owner))
			.containsEntry("access", level)
			.containsEntry("draft", draftOf(workflow))
			.containsEntry("warnings", List.of());
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@MethodSource("entries")
	void listShowsTheWorkflowWithTheLevelOfTheSenderWhenAnEntryGivesTheLevel(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String key = make(owner, named("Sync tickets"));
		setEntries(key, everyone ? everyoneEntry(level) : userEntry(reader, level));

		assertThat(listOf(reader)).as("the list of the user with the access level")
			.containsExactly(listEntry(key, "Sync tickets", owner, level));
	}

	/** An ACL entry for everyone has the access level {@code delete} or lower. */
	static Stream<Arguments> entries() {
		return Stream.of(arguments(false, "view"), arguments(false, "execute"), arguments(false, "edit"),
				arguments(false, "delete"), arguments(false, "admin"), arguments(true, "view"),
				arguments(true, "execute"), arguments(true, "edit"), arguments(true, "delete"));
	}

	/** The order of the stored entries has no effect, so the second workflow has them in the other order. */
	@ParameterizedTest(name = "{0} for the user and {1} for everyone give {2}")
	@CsvSource({ "edit, view, edit", "view, execute, execute" })
	void readAndListShowTheHigherLevelWhenTheUserAndEveryoneHaveAnEntry(String ofTheUser, String ofEveryone,
			String higher) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String first = make(owner, named("Close tickets"));
		String second = make(owner, named("Sync tickets"));
		setEntries(first, userEntry(reader, ofTheUser), everyoneEntry(ofEveryone));
		setEntries(second, everyoneEntry(ofEveryone), userEntry(reader, ofTheUser));

		assertThat(listOf(reader)).as("the list")
			.containsExactly(listEntry(first, "Close tickets", owner, higher),
					listEntry(second, "Sync tickets", owner, higher));
		assertThat(readBy(reader, first)).as("the read of the first workflow").containsEntry("access", higher);
		assertThat(readBy(reader, second)).as("the read of the second workflow").containsEntry("access", higher);
	}

	/**
	 * The own workflow is between the 2 shared ones in the order of the names, not case-sensitive. The workflow with an
	 * ACL entry for another OpenCelium user and the one without an ACL entry are not in the list.
	 */
	@Test
	void listGivesTheOwnAndTheSharedWorkflowsInTheOrderOfTheNamesWhenOtherWorkflowsGiveTheSenderNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String gamma = make(owner, named("Gamma"));
		String beta = make(reader, named("beta"));
		String alpha = make(owner, named("Alpha"));
		make(owner, named("delta"));
		setEntries(make(owner, named("epsilon")), userEntry(aMember(), "admin"));
		setEntries(alpha, userEntry(reader, "view"));
		setEntries(gamma, everyoneEntry("execute"));

		assertThat(listOf(reader)).as("the list")
			.containsExactly(listEntry(alpha, "Alpha", owner, "view"), listEntry(beta, "beta", reader, "admin"),
					listEntry(gamma, "Gamma", owner, "execute"));
	}

	/** The ACL entry gives the tenant admin {@code view}, but the tenant admin has {@code admin} on each workflow. */
	@Test
	void listShowsAdminAndGivesEachWorkflowOnlyWithAllTrueWhenTheTenantAdminHasAnEntryView() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String shared = make(owner, named("Alpha"));
		String own = make(admin, named("beta"));
		String other = make(owner, named("Gamma"));
		setEntries(shared, userEntry(admin, "view"));

		List<Map<String, Object>> withoutAll = listOf(admin);
		List<Map<String, Object>> withAll = WorkflowRequests
			.entriesOf(WorkflowRequests.listAll(mvc, admin.sessionJwt()));

		assertThat(withoutAll).as("the list of the tenant admin")
			.containsExactly(listEntry(shared, "Alpha", owner, "admin"), listEntry(own, "beta", admin, "admin"));
		assertThat(withAll).as("the list of the tenant admin with all=true")
			.containsExactly(listEntry(shared, "Alpha", owner, "admin"), listEntry(own, "beta", admin, "admin"),
					listEntry(other, "Gamma", owner, "admin"));
		assertThat(readBy(admin, shared)).as("the read of the shared workflow").containsEntry("access", "admin");
		assertThat(readBy(admin, other)).as("the read of the other workflow").containsEntry("access", "admin");
	}

	/** The workflow has no ACL entry, so only the role {@code ADMIN} of the session JWT gives the 2 senders the read. */
	@Test
	void readGivesTheWorkflowWithAdminWhenTheTenantAdminWasDeletedOrLostTheRoleAfterItsLogin() {
		String key = make(aMember(), named("Sync tickets"));
		LoggedInUser deleted = anAdmin();
		LoggedInUser withoutTheRole = anAdmin();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(UserRequests.delete(mvc, defaultAdmin, deleted.userId())).as("the delete of the tenant admin")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(UserRequests.change(mvc, defaultAdmin, withoutTheRole.userId(), "{\"roles\": [\"MEMBER\"]}"))
			.as("the change of the roles")
			.hasStatusOk();

		MvcTestResult ofTheDeleted = WorkflowRequests.read(mvc, deleted.sessionJwt(), key);
		MvcTestResult withoutTheStoredRole = WorkflowRequests.read(mvc, withoutTheRole.sessionJwt(), key);

		assertThat(ofTheDeleted).as("the read of the deleted tenant admin").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(ofTheDeleted)).containsEntry("key", key).containsEntry("access", "admin");
		assertThat(withoutTheStoredRole).as("the read of the sender without the stored role").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(withoutTheStoredRole)).containsEntry("key", key)
			.containsEntry("access", "admin");
	}

	/**
	 * The share of the workflow gives no access level on the connector and on the global variable, so the 2 do not exist
	 * for the reader.
	 */
	@Test
	void readShowsTheKeyOfTheConnectorAndTheNameOfTheGlobalVariableWithAWarningWhenTheReaderHasNoAccessToThem() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String name = GlobalVariableRequests.aName();
		String variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString()));
		ObjectNode workflow = withAnOperationAndAReport(connector, name);
		String key = make(owner, workflow);
		setEntries(key, userEntry(reader, "view"));

		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).containsEntry("draft", draftOf(workflow));
		assertThat(warningsOf(read)).as("the warnings of the reader")
			.containsExactlyInAnyOrder(
					tuple("getTickets_1", "/draft/nodes/getTickets_1/connector", "connector-not-usable"),
					tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body", "global-variable-not-usable"));
		assertThat(readBy(owner, key)).as("the read of the owner").containsEntry("warnings", List.of());
		LoginRequests.assertProblem(ConnectorRequests.read(mvc, reader.sessionJwt(), connector), HttpStatus.NOT_FOUND,
				"connector-not-found");
		LoginRequests.assertProblem(GlobalVariableRequests.read(mvc, reader.sessionJwt(), variable),
				HttpStatus.NOT_FOUND, "global-variable-not-found");
	}

	/** The bodies are read forms with another access level than the one that the sender has. */
	@Test
	void makeChangeAndCheckIgnoreTheAccessLevelOfTheBodyWhenItIsNotTheOneOfTheSender() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(),
				named("Sync tickets").put("access", "view").toString());
		String key = WorkflowRequests.keyOf(make);
		setEntries(key, userEntry(editor, "edit"));
		ObjectNode body = named("Sync orders").put("access", "admin");
		MvcTestResult check = WorkflowRequests.check(mvc, editor.sessionJwt(),
				body.deepCopy().put("key", key).toString());
		MvcTestResult change = WorkflowRequests.change(mvc, editor.sessionJwt(), key, FIRST_ETAG, body.toString());

		assertThat(WorkflowRequests.fieldsOf(make)).as("the make").containsEntry("access", "admin");
		assertThat(check).as("the check").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(check)).as("the check").containsEntry("errors", List.of());
		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the change").containsEntry("name", "Sync orders")
			.containsEntry("access", "edit");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow")
			.containsEntry("acl", List.of(userEntry(editor, "edit")));
		assertThat(readBy(editor, key)).as("the read after the change").containsEntry("access", "edit");
	}

	/** The owner deletes the workflow after the reads, so that the 2 responses for 1 key can be equal in each byte. */
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheOnlyEntryNamesAnotherUser() {
		LoggedInUser owner = aMember();
		LoggedInUser ofTheEntry = aMember();
		LoggedInUser other = aMember();
		String key = make(owner, named("Sync tickets"));
		setEntries(key, userEntry(ofTheEntry, "view"));

		MvcTestResult withTheEntry = WorkflowRequests.read(mvc, ofTheEntry.sessionJwt(), key);
		MvcTestResult withoutAccess = WorkflowRequests.read(mvc, other.sessionJwt(), key);

		assertThat(withTheEntry).as("the read of the user of the entry").hasStatusOk();
		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(withoutAccess.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = WorkflowRequests.read(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/** The test moves the stored workflow to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void readGivesNotFoundAndTheListIsEmptyWhenTheWorkflowWithTheEntriesIsInAnotherTenant() {
		LoggedInUser reader = aMember();
		String key = make(aMember(), named("Sync tickets"));
		setEntries(key, userEntry(reader, "admin"), everyoneEntry("view"));
		assertThat(readBy(reader, key)).as("the read in the current tenant").containsEntry("access", "admin");

		StoredWorkflows.setField(mongo, key, "tenantId", "another-tenant");

		LoginRequests.assertProblem(WorkflowRequests.read(mvc, reader.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		assertThat(listOf(reader)).as("the list of the user with the entry").isEmpty();
	}

	/** The test finds the index by its fields, so the name of the index is free. */
	@Test
	void startupCreatesAnIndexThatIsNotUniqueOnTheTenantTheSubjectKindAndTheUserIdOfTheAclEntries() {
		List<IndexInfo> indexes = mongo.indexOps(StoredWorkflows.COLLECTION).getIndexInfo();

		assertThat(indexes).as("the indexes of the workflows")
			.filteredOn(index -> index.getIndexFields().stream().map(IndexField::getKey).toList()
				.equals(List.of("tenantId", "acl.kind", "acl.userId")))
			.singleElement()
			.satisfies(index -> assertThat(index.isUnique()).as("unique").isFalse());
	}

	/**
	 * The tenant has 300 more workflows of other owners, each with an ACL entry for another OpenCelium user. The profiler
	 * of the database counts the documents that the database reads for the list. Without an index on the ACL entries, the
	 * database reads each workflow of the tenant.
	 */
	@Test
	void listReadsOnlyAFewWorkflowsOfTheDatabaseWhenTheTenantHasManyWorkflowsWithoutAccessForTheSender() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String own = make(reader, named("Alpha"));
		String forTheUser = make(owner, named("beta"));
		String forEveryone = make(owner, named("Gamma"));
		setEntries(forTheUser, userEntry(reader, "view"));
		setEntries(forEveryone, everyoneEntry("view"));
		addWorkflowsWithoutAccess(300, StoredWorkflows.workflow(mongo, forTheUser));
		List<Map<String, Object>> list = new ArrayList<>();

		long read = documentsReadBy(() -> list.addAll(listOf(reader)));

		assertThat(list).extracting(entry -> entry.get("key")).as("the workflow keys of the list")
			.containsExactly(own, forTheUser, forEveryone);
		assertThat(read).as("the workflows that the database reads").isBetween(3L, 30L);
	}

	/** Stores copies of the workflow, each with a new owner and an ACL entry for a user ID that no test uses. */
	private void addWorkflowsWithoutAccess(int number, Document workflow) {
		List<Document> others = IntStream.range(0, number)
			.mapToObj(index -> new Document(workflow).append("_id", "without-access-" + index)
				.append("owner", new ObjectId().toHexString())
				.append("acl", List.of(new Document("kind", "user").append("userId", new ObjectId().toHexString())
					.append("level", "view"))))
			.toList();
		mongo.getCollection(StoredWorkflows.COLLECTION).insertMany(others);
	}

	/** Runs the request with the profiler of the database, and gives the number of the workflows that MongoDB read. */
	private long documentsReadBy(Runnable request) {
		MongoDatabase database = mongo.getDb();
		database.runCommand(new Document("profile", 2));
		try {
			request.run();
		}
		finally {
			database.runCommand(new Document("profile", 0));
		}
		long read = 0;
		for (Document operation : database.getCollection("system.profile")
			.find(new Document("ns", database.getName() + "." + StoredWorkflows.COLLECTION)
				.append("docsExamined", new Document("$exists", true)))) {
			read += operation.get("docsExamined", Number.class).longValue();
		}
		return read;
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** Replaces the stored ACL entries of the workflow. */
	private void setEntries(String key, Document... entries) {
		StoredWorkflows.setField(mongo, key, "acl", List.of(entries));
	}

	/** The fields of the read form for the reader, who must have access. */
	private Map<String, Object> readBy(LoggedInUser reader, String key) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the workflow").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/** The entries of the list without {@code all=true}, in the order of the list. */
	private List<Map<String, Object>> listOf(LoggedInUser reader) {
		return WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, reader.sessionJwt()));
	}

	/** Each field of the entry of the list for a workflow without a description. */
	private Map<String, Object> listEntry(String key, String name, LoggedInUser owner, String access) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("key", key);
		entry.put("name", name);
		entry.put("description", null);
		entry.put("owner", usernameOf(owner));
		entry.put("access", access);
		return entry;
	}

	/** Each warning of the read: the alias, the JSON Pointer and the code. */
	private static List<Tuple> warningsOf(MvcTestResult read) {
		return ((List<?>) WorkflowRequests.fieldsOf(read).get("warnings")).stream()
			.map(entry -> (Map<?, ?>) entry)
			.map(entry -> tuple(entry.get("alias"), entry.get("path"), entry.get("code")))
			.toList();
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

	/** A correct workflow with the name and 1 raw request. */
	private static ObjectNode named(String name) {
		return WorkflowFixture.withNode("request_1", REQUEST).put("name", name);
	}

	/** A correct workflow: a connector operation, and then a raw request that names the global variable. */
	private static ObjectNode withAnOperationAndAReport(String connector, String globalVariable) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "operation", "connector": "KEY", "operation": "getTicket", "method": "GET",
				  "url": "{url}/tickets", "request": { "header": { "Authorization": "{authorization}" } } }
				""".replace("KEY", connector));
		nodes.put("sendReport_1", """
				{ "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
				  "request": { "body": "{#global.NAME}" } }
				""".replace("NAME", globalVariable));
		return WorkflowFixture.withNodes(nodes);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** A new OpenCelium user with the role {@code ADMIN}, a tenant admin, logged in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String usernameOf(LoggedInUser user) {
		return LoginRequests.usernameOf(mongo, user);
	}

}
