package io.opencelium.core.workflow.store;

import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Core handles 1 workflow request at a time for each OpenCelium user, until it sent the full response. A workflow can need many
 * times the memory of its JSON text, so a client that opens many reads and stops reading could fill the memory of core.
 * Another request of the same user waits for the end of the first one, and after 5 seconds it gets the status code 503 and
 * {@code workflows-busy}. Only 10 requests of a user can wait. The delete, the access and other OpenCelium users do not
 * wait.
 * <p>
 * The test runs the application with Tomcat. The first request is a connection that reads only the start of a response of
 * about 9 MB, which is more than the buffers of the connection hold, so core cannot end the response.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Timeout(60)
class OneWorkflowRequestForEachUserTest {

	private static final String BUSY = "workflows-busy";

	private static final String PATH = WorkflowRequests.PATH;

	private static final String TEMPLATES = WorkflowTemplateRequests.PATH;

	private static final String JSON = "application/json";

	/** A text of the large workflow, far larger than the buffers of each operating system. */
	private static final String LARGE_TEXT = "d".repeat(9_000_000);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OneWorkflowRequestForEachUserTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void eachRequestWithAFullWorkflowGivesWorkflowsBusyOnlyToTheSameUserWhileCoreStillSendsARead() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = makeALargeWorkflow(owner);
		String small = make(owner, "The small workflow");
		String newWorkflow = WorkflowFixture.withRequestBody("The new workflow", "\"a\"");
		String patch = "[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"The new name\" } ]";

		try (Socket _ = http().startAndStopReading(owner, PATH + "/" + key)) {
			List<CompletableFuture<HttpResponse<String>>> requests = List.of(
					http().send(owner, "GET", PATH),
					http().send(owner, "HEAD", PATH),
					http().send(owner, "GET", PATH + "?all=true"),
					http().send(owner, "GET", PATH + "/" + key),
					http().send(owner, "HEAD", PATH + "/" + key),
					http().send(owner, "GET", PATH + "/" + small),
					http().send(owner, "POST", WorkflowRequests.CHECK_PATH, JSON, newWorkflow),
					http().send(owner, "POST", PATH, JSON, newWorkflow),
					http().send(owner, "PUT", PATH + "/" + key, JSON, newWorkflow),
					http().send(owner, "PATCH", PATH + "/" + key, WorkflowRequests.JSON_PATCH, patch),
					http().send(owner, "PATCH", PATH + "/" + small, WorkflowRequests.JSON_PATCH, patch));

			HttpCalls.assertStatusAtOnce(http().send(other, "GET", PATH), 200, "the list of another user");
			HttpCalls.assertStatusAtOnce(http().send(owner, "GET", PATH + "/" + key + "/access"), 200, "the access");
			HttpCalls.assertAllBusyAndOnlyOneAtOnce(requests, BUSY);
			HttpCalls.assertStatusAtOnce(http().send(owner, "DELETE", PATH + "/" + small), 204, "the delete");
		}

		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments(new Document("owner", owner.userId())))
			.as("the workflows of the owner")
			.isEqualTo(1);
		assertThat(StoredWorkflows.workflow(mongo, key).getString("name")).as("the name of the workflow")
			.isEqualTo("The large workflow");
	}

	@Test
	void readGivesTheWorkflowWhenTheFirstReadEndsDuringTheWait() throws Exception {
		LoggedInUser owner = aMember();
		String key = makeALargeWorkflow(owner);
		CompletableFuture<HttpResponse<String>> second;

		try (Socket _ = http().startAndStopReading(owner, PATH + "/" + key)) {
			second = http().send(owner, "GET", PATH + "/" + key);
			assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).as("the second read during the first one")
				.isInstanceOf(TimeoutException.class);
		}

		HttpResponse<String> response = HttpCalls.responseOf(second);
		assertThat(response.statusCode()).as("the second read").isEqualTo(200);
		assertThat(JsonPath.<String>read(response.body(), "$.description")).as("its description")
			.hasSize(LARGE_TEXT.length());
	}

	/** Each refused request took the place before its refusal. */
	@Test
	void listGivesTheWorkflowsAtOnceWhenCoreRefusedTheRequestsBefore() throws Exception {
		LoggedInUser member = aMember();

		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH + "?all=true"), 403, "the list of the tenant");
		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH + "/unknown"), 404, "the read of an unknown key");
		HttpCalls.assertStatusAtOnce(http().send(member, "POST", PATH, JSON, "{}"), 400, "the make without a name");
		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH), 200, "the next list");
	}

	/** The requests of the workflow templates and of the workflows are in 1 line for each user. */
	@Test
	void eachRequestGivesWorkflowsBusyOnlyToTheSameUserWhileCoreStillSendsAReadOfAWorkflowTemplate() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = make(owner, "The small workflow");
		String large = make(owner, "The large workflow");
		StoredWorkflows.setField(mongo, large, "nodes.request_1.request.body", LARGE_TEXT);
		String template = TEMPLATES + "/" + WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc,
				owner.sessionJwt(), WorkflowTemplateRequests.body("The large template", large).toString()));
		String newTemplate = WorkflowTemplateRequests.body("The new template", workflow).toString();
		String newWorkflow = WorkflowFixture.withRequestBody("The new workflow", "\"a\"");

		try (Socket _ = http().startAndStopReading(owner, template)) {
			List<CompletableFuture<HttpResponse<String>>> requests = List.of(
					http().send(owner, "GET", template),
					http().send(owner, "HEAD", template),
					http().send(owner, "GET", TEMPLATES + "/unknown"),
					http().send(owner, "POST", TEMPLATES, JSON, newTemplate),
					http().send(owner, "POST", TEMPLATES, JSON, "{}"),
					http().send(owner, "GET", PATH),
					http().send(owner, "HEAD", PATH),
					http().send(owner, "GET", PATH + "/" + workflow),
					http().send(owner, "HEAD", PATH + "/" + workflow),
					http().send(owner, "POST", WorkflowRequests.CHECK_PATH, JSON, newWorkflow),
					http().send(owner, "POST", PATH, JSON, newWorkflow));

			HttpCalls.assertStatusAtOnce(http().send(other, "GET", template), 404, "the read of another user");
			HttpCalls.assertAllBusyAndOnlyOneAtOnce(requests, BUSY);
		}

		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isEqualTo(1);
	}

	/** Each refused request took the place before its refusal. */
	@Test
	void listGivesTheWorkflowsAtOnceWhenCoreRefusedTheRequestsOfTheWorkflowTemplatesBefore() throws Exception {
		LoggedInUser member = aMember();

		HttpCalls.assertStatusAtOnce(http().send(member, "GET", TEMPLATES + "/unknown"), 404,
				"the read of an unknown key");
		HttpCalls.assertStatusAtOnce(http().send(member, "POST", TEMPLATES, JSON, "{}"), 400, "the make without a name");
		HttpCalls.assertStatusAtOnce(http().send(member, "GET", PATH), 200, "the next list");
	}

	/** The 2 deletes of the workflow templates do not wait, the same as the delete of a workflow. */
	@Test
	void eachRequestExceptTheDeletesGivesWorkflowsBusyWhileCoreStillSendsAReadOfAWorkflowTemplate() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = make(owner, "The small workflow");
		String large = make(owner, "The large workflow");
		StoredWorkflows.setField(mongo, large, "nodes.request_1.request.body", LARGE_TEXT);
		String largeKey = makeTemplate(owner, "The large template", large);
		String small = makeTemplate(owner, "The small template", workflow);
		String third = makeTemplate(owner, "The third template", workflow);
		String newName = "{\"name\": \"The new name\"}";
		String file = WorkflowTemplateRequests.file("The new template", Map.of(), WorkflowFixture.withASequence())
			.toString();
		String directDownload = WorkflowTemplateRequests.body("The new template", workflow).toString();
		String use = WorkflowTemplateRequests.useBody("The new workflow", Map.of()).toString();

		try (Socket _ = http().startAndStopReading(owner, TEMPLATES + "/" + largeKey)) {
			List<CompletableFuture<HttpResponse<String>>> requests = List.of(
					http().send(owner, "GET", TEMPLATES),
					http().send(owner, "HEAD", TEMPLATES),
					http().send(owner, "GET", TEMPLATES + "?all=true"),
					http().send(owner, "PATCH", TEMPLATES + "/" + largeKey, JSON, newName),
					http().send(owner, "PATCH", TEMPLATES + "/" + small, JSON, newName),
					http().send(owner, "POST", WorkflowTemplateRequests.UPLOAD_PATH, JSON, file),
					http().send(owner, "POST", WorkflowTemplateRequests.DIRECT_DOWNLOAD_PATH, JSON, directDownload),
					http().send(owner, "GET", TEMPLATES + "/" + small + "/file"),
					http().send(owner, "POST", TEMPLATES + "/" + small + "/workflows", JSON, use),
					http().send(owner, "GET", PATH),
					http().send(owner, "GET", PATH + "/" + workflow));

			HttpCalls.assertStatusAtOnce(http().send(other, "GET", TEMPLATES), 200, "the list of another user");
			HttpCalls.assertAllBusyAndOnlyOneAtOnce(requests, BUSY);
			HttpCalls.assertStatusAtOnce(http().send(owner, "DELETE", TEMPLATES + "/" + small), 204, "the delete of 1");
			HttpCalls.assertStatusAtOnce(http().send(owner, "POST", WorkflowTemplateRequests.DELETE_PATH, JSON,
					WorkflowTemplateRequests.keysBody(third)), 204, "the delete of a list");
		}

		assertThat(WorkflowTemplateRequests.onlyOneOf(mongo, owner).getString("name"))
			.as("the name of the only workflow template of the owner")
			.isEqualTo("The large template");
		assertThat(StoredWorkflows.countOf(mongo, owner)).as("the workflows of the owner").isEqualTo(2);
	}

	/** Each refused request took the place before its refusal. */
	@Test
	void listGivesTheWorkflowTemplatesAtOnceWhenCoreRefusedTheListAndTheChangeBefore() throws Exception {
		LoggedInUser member = aMember();

		HttpCalls.assertStatusAtOnce(http().send(member, "GET", TEMPLATES + "?all=true"), 403, "the list of the tenant");
		HttpCalls.assertStatusAtOnce(http().send(member, "PATCH", TEMPLATES + "/unknown", JSON, "{\"name\": \"a\"}"),
				404, "the change of an unknown key");
		HttpCalls.assertStatusAtOnce(http().send(member, "GET", TEMPLATES), 200, "the next list");
	}

	private HttpCalls http() {
		return new HttpCalls(port);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeALargeWorkflow(LoggedInUser owner) {
		String key = make(owner, "The large workflow");
		StoredWorkflows.setField(mongo, key, "description", LARGE_TEXT);
		return key;
	}

	private String makeTemplate(LoggedInUser owner, String name, String workflow) {
		return WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflow).toString()));
	}

	private String make(LoggedInUser owner, String name) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withRequestBody(name, "\"a\"")));
	}

}
