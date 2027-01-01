package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class LegacyTemplateUploadIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateUploadIntegrationTest.class, () -> dataDir);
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
	void uploadGivesCreatedAndTheDownloadATemplateFileOfFormat1WhenTheFileIsOld() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, OldTemplateFiles.correct());

		String key = WorkflowTemplateRequests.keyOf(upload);
		Map<String, Object> made = WorkflowRequests.fieldsOf(upload);
		assertThat(made).containsEntry("name", "Tickets to CMDB")
			.containsEntry("description", "Makes a CI for each open ticket.")
			.containsEntry("access", "admin")
			.containsEntry("connectors", Map.of("connector_1", Map.of("invoker", "Service Desk"), "connector_2",
					Map.of("invoker", "CMDB")));
		assertThat(nodesOf(made)).containsKeys("tickets_read_1", "if_1", "cmdb_objects_create_1", "loop_1",
				"tickets_read_2", "notify_1");
		assertThat((List<?>) made.get("warnings")).as("the warnings").isNotEmpty();
		assertThat(WorkflowTemplateRequests
			.fileOf(WorkflowTemplateRequests.downloadFile(mvc, sender.sessionJwt(), key), "Tickets to CMDB.json"))
			.isEqualTo(Map.of("format", 1, "name", "Tickets to CMDB", "description", "Makes a CI for each open ticket.",
					"connectors", made.get("connectors"), "draft", made.get("draft")));
	}

	@Test
	void uploadGivesNameInUseAndKeeps1WorkflowTemplateWhenTheSenderHasTheNameInOtherCase() {
		LoggedInUser sender = aMember();
		WorkflowTemplateRequests.keyOf(upload(sender, OldTemplateFiles.correct()));

		MvcTestResult second = upload(sender, OldTemplateFiles.correct().put("name", "TICKETS TO cmdb"));

		LoginRequests.assertProblem(second, HttpStatus.CONFLICT, "workflow-template-name-in-use");
		assertKeeps(1, sender);
	}

	@Test
	void uploadNamesTheIndexAndKeepsNothingWhenAnIndexOccurs2Times() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(OldTemplateFiles.method("0", "tickets.read"),
				OldTemplateFiles.condition("1"), OldTemplateFiles.method("1", "tickets.make")));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", "1");
		assertKeeps(0, sender);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesAgainstARuleOfAnUpload")
	void uploadNamesThePathInTheConvertedFileAndKeepsNothingWhenItBreaksARuleOfAnUpload(String rule, ObjectNode file,
			String path) {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, file);

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		List<String> paths = JsonPath.read(LoginRequests.bodyOf(upload), "$.errors[*].path");
		assertThat(paths).as("the paths of the errors").contains(path);
		assertKeeps(0, sender);
	}

	static Stream<Arguments> filesAgainstARuleOfAnUpload() {
		return Stream.of(
				arguments("a name of 101 characters", OldTemplateFiles.correct().put("name", "x".repeat(101)), "/name"),
				arguments("no method", OldTemplateFiles.withSteps(), "/draft/nodes"));
	}

	private void assertKeeps(long templates, LoggedInUser sender) {
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender")
			.isEqualTo(templates);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private MvcTestResult upload(LoggedInUser sender, ObjectNode file) {
		return WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> nodesOf(Map<String, Object> template) {
		return (Map<String, Object>) ((Map<String, Object>) template.get("draft")).get("nodes");
	}

}
