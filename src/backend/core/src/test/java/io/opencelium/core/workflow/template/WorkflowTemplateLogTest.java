package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// An operator can set these levels to follow a request. The web layer of Spring writes the full body of a response
/// only at the level TRACE.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowTemplateLogTest {

	private static final Map<String, LogLevel> LEVELS = Map.of("org.springframework.web", LogLevel.TRACE,
			"org.springframework.data.mongodb", LogLevel.DEBUG, "io.opencelium", LogLevel.DEBUG);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final Map<String, LogLevel> configuredLevels = new LinkedHashMap<>();

	private final String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");

	@BeforeEach
	void setTheLevels() {
		LEVELS.forEach((logger, level) -> {
			configuredLevels.put(logger, logging.getLoggerConfiguration(logger).getConfiguredLevel());
			logging.setLogLevel(logger, level);
		});
	}

	/// A log level belongs to the JVM, so it must not stay for the next test class.
	@AfterEach
	void setTheConfiguredLevelsAgain() {
		configuredLevels.forEach(logging::setLogLevel);
	}

	@Test
	void makeAndReadShowNoValueOfANodeInTheLogWhenCoreKeepsAndRefusesAWorkflowTemplate(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = makeAWorkflowWithTheMarker(owner);

		MvcTestResult make = make(owner, "Tickets to CMDB", workflow);
		String key = WorkflowTemplateRequests.keyOf(make);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);
		LoginRequests.assertProblem(make(owner, "Tickets to CMDB", workflow), HttpStatus.CONFLICT,
				"workflow-template-name-in-use");
		StoredWorkflows.setField(mongo, workflow, "nodes.request_1.colour", marker);
		MvcTestResult refused = make(owner, "Tickets to CMDB 2", workflow);

		assertThat(read).as("the read").hasStatusOk().bodyText().contains(marker);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		assertThat(refused).bodyText().as("the refused make").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void useShowsNoValueOfANodeInTheLogWhenCoreKeepsAndRefusesAWorkflow(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String template = WorkflowTemplateRequests
			.keyOf(make(owner, "Tickets to CMDB", makeAWorkflowWithTheMarker(owner)));

		MvcTestResult use = use(owner, template, "Tickets Berlin");
		LoginRequests.assertProblem(use(owner, template, "Tickets Berlin"), HttpStatus.CONFLICT,
				"workflow-name-in-use");
		WorkflowTemplateRequests.setField(mongo, template, "nodes.request_1.colour", marker);
		MvcTestResult refused = use(owner, template, "Tickets Hamburg");

		assertThat(use).as("the use").hasStatus(HttpStatus.CREATED).bodyText().contains(marker);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-workflow");
		assertThat(refused).bodyText().as("the refused use").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void downloadsShowNoValueOfANodeInTheLogWhenCoreGivesAndRefusesATemplateFile(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = makeAWorkflowWithTheMarker(owner);
		String template = WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));

		MvcTestResult file = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), template);
		MvcTestResult direct = downloadDirectly(owner, workflow, true);
		MvcTestResult withAWarning = downloadDirectly(owner, workflow, false);
		StoredWorkflows.setField(mongo, workflow, "nodes.request_1.colour", marker);
		MvcTestResult withAnError = downloadDirectly(owner, workflow, true);

		assertThat(file).as("the file of the workflow template").hasStatusOk().bodyText().contains(marker);
		assertThat(direct).as("the file of the workflow").hasStatusOk().bodyText().contains(marker);
		LoginRequests.assertProblem(withAWarning, HttpStatus.BAD_REQUEST, "possible-credential");
		assertThat(withAWarning).bodyText().as("the refusal of the typed value").doesNotContain(marker);
		LoginRequests.assertProblem(withAnError, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		assertThat(withAnError).bodyText().as("the refusal of the content").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void uploadShowsNoValueOfANodeInTheLogWhenCoreKeepsAndRefusesATemplateFile(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode file = WorkflowTemplateRequests.file("Tickets to CMDB", Map.of(), aWorkflowWithTheMarker());

		MvcTestResult upload = upload(owner, file);
		MvcTestResult withANameInUse = upload(owner, file);
		((ObjectNode) file.at("/draft/nodes/request_1")).put("colour", marker);
		MvcTestResult withAnError = upload(owner, file.put("name", "Tickets to CMDB 2"));
		MvcTestResult withAnotherFormat = upload(owner, file.put("format", 2));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED).bodyText().contains(marker);
		LoginRequests.assertProblem(withANameInUse, HttpStatus.CONFLICT, "workflow-template-name-in-use");
		LoginRequests.assertProblem(withAnError, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		LoginRequests.assertProblem(withAnotherFormat, HttpStatus.BAD_REQUEST, "unknown-template-format");
		for (MvcTestResult refused : List.of(withANameInUse, withAnError, withAnotherFormat)) {
			assertThat(refused).bodyText().as("the refused upload").doesNotContain(marker);
		}
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/// The exception of the database holds the refused name, which is also a value of the node.
	@Test
	void makeShowsNoValueInTheResponseAndInTheLogWhenTheDatabaseRefusesTheWorkflowTemplate(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = makeAWorkflowWithTheMarker(owner);
		WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));

		MvcTestResult make;
		setRuleOfTheCollection(WorkflowTemplateRequests.COLLECTION, refusesTheMarkerAsTheName());
		try {
			make = make(owner, marker, workflow);
		}
		finally {
			setRuleOfTheCollection(WorkflowTemplateRequests.COLLECTION, new Document());
		}

		assertThat(make).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isEqualTo(1);
	}

	/// The exception of the database holds the refused name, which is also a value of the node.
	@Test
	void useShowsNoValueInTheResponseAndInTheLogWhenTheDatabaseRefusesTheWorkflow(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String template = WorkflowTemplateRequests
			.keyOf(make(owner, "Tickets to CMDB", makeAWorkflowWithTheMarker(owner)));

		MvcTestResult use;
		setRuleOfTheCollection(StoredWorkflows.COLLECTION, refusesTheMarkerAsTheName());
		try {
			use = use(owner, template, marker);
		}
		finally {
			setRuleOfTheCollection(StoredWorkflows.COLLECTION, new Document());
		}

		LoginRequests.assertProblem(use, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		assertThat(use).bodyText().as("the response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
		assertThat(StoredWorkflows.countOf(mongo, owner)).as("the workflows of the owner").isEqualTo(1);
	}

	/// The new name is also a value of the node.
	@Test
	void changeShowsNoValueOfANodeInTheLogWhenCoreKeepsAndRefusesIt(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String template = WorkflowTemplateRequests
			.keyOf(make(owner, "Tickets to CMDB", makeAWorkflowWithTheMarker(owner)));

		MvcTestResult change = change(owner, template, "\"1\"", "{\"name\": \"" + marker + "\"}");
		MvcTestResult withAnOldRevision = change(owner, template, "\"1\"", "{\"name\": \"" + marker + "\"}");
		MvcTestResult ofTheDraft = change(owner, template, "\"2\"",
				"{\"draft\": {\"nodes\": {\"" + marker + "\": {\"url\": \"" + marker + "\"}}}}");
		MvcTestResult withALongName = change(owner, template, "\"2\"", "{\"name\": \"" + marker.repeat(3) + "\"}");

		assertThat(change).as("the change").hasStatusOk().bodyText().contains(marker);
		LoginRequests.assertProblem(withAnOldRevision, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		LoginRequests.assertProblem(ofTheDraft, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		LoginRequests.assertProblem(withALongName, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		for (MvcTestResult refused : List.of(withAnOldRevision, ofTheDraft, withALongName)) {
			assertThat(refused).bodyText().as("the refused change").doesNotContain(marker);
		}
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void listAndDeletesShowNoValueOfANodeInTheLogWhenCoreListsAndDeletesWorkflowTemplates(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = makeAWorkflowWithTheMarker(owner);
		String first = WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB", workflow));
		String second = WorkflowTemplateRequests.keyOf(make(owner, "Tickets to CMDB 2", workflow));

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, owner.sessionJwt());
		MvcTestResult refused = WorkflowTemplateRequests.deleteWithBody(mvc, owner.sessionJwt(),
				"{\"keys\": [\"" + second + "\"], \"" + marker + "\": \"" + marker + "\"}");
		MvcTestResult delete = WorkflowTemplateRequests.delete(mvc, owner.sessionJwt(), first);
		MvcTestResult deleteOfTheList = WorkflowTemplateRequests.deleteList(mvc, owner.sessionJwt(), second);

		assertThat(list).as("the list").hasStatusOk().bodyText().contains(first, second).doesNotContain(marker);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-delete-request");
		assertThat(refused).bodyText().as("the refused delete").doesNotContain(marker);
		assertThat(delete).as("the delete of 1").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(deleteOfTheList).as("the delete of a list").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/// The exception of the database holds the refused name, which is also a value of the node.
	@Test
	void changeShowsNoValueInTheResponseAndInTheLogWhenTheDatabaseRefusesTheWorkflowTemplate(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String template = WorkflowTemplateRequests
			.keyOf(make(owner, "Tickets to CMDB", makeAWorkflowWithTheMarker(owner)));

		MvcTestResult change;
		setRuleOfTheCollection(WorkflowTemplateRequests.COLLECTION, refusesTheMarkerAsTheName());
		try {
			change = change(owner, template, "\"1\"", "{\"name\": \"" + marker + "\"}");
		}
		finally {
			setRuleOfTheCollection(WorkflowTemplateRequests.COLLECTION, new Document());
		}

		assertThat(change).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
		assertThat(WorkflowTemplateRequests.onlyOneOf(mongo, owner)).as("the stored workflow template")
			.containsEntry("name", "Tickets to CMDB");
	}

	private Document refusesTheMarkerAsTheName() {
		return new Document("name", new Document("$ne", marker));
	}

	/// MongoDB refuses each new document that does not match the rule; an empty rule permits each one.
	private void setRuleOfTheCollection(String collection, Document rule) {
		mongo.getDb().runCommand(new Document("collMod", collection).append("validator", rule));
	}

	private String makeAWorkflowWithTheMarker(LoggedInUser owner) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), aWorkflowWithTheMarker().toString()));
	}

	private ObjectNode aWorkflowWithTheMarker() {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "name": "MARKER", "method": "POST", "url": "https://api.example.com/MARKER",
				  "request": { "query": { "state": "MARKER" }, "header": { "X-Api-Key": "MARKER" },
				    "body": { "text": "MARKER" } } }
				""".replace("MARKER", marker));
	}

	private MvcTestResult make(LoggedInUser sender, String name, String workflow) {
		return WorkflowTemplateRequests.make(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflow).toString());
	}

	private MvcTestResult downloadDirectly(LoggedInUser sender, String workflow, boolean acceptWarnings) {
		return WorkflowTemplateRequests.downloadDirectly(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow)
					.put("acceptWarnings", acceptWarnings)
					.toString());
	}

	private MvcTestResult upload(LoggedInUser sender, ObjectNode file) {
		return WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());
	}

	private MvcTestResult change(LoggedInUser sender, String template, String ifMatch, String body) {
		return WorkflowTemplateRequests.change(mvc, sender.sessionJwt(), template, ifMatch, body);
	}

	private MvcTestResult use(LoggedInUser sender, String template, String name) {
		return WorkflowTemplateRequests.use(mvc, sender.sessionJwt(), template,
				WorkflowTemplateRequests.useBody(name, Map.of()).toString());
	}

}
