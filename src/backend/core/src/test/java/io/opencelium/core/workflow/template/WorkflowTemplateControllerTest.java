package io.opencelium.core.workflow.template;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.facts.GlobalVariableFacts;
import io.opencelium.core.workflow.TriggersOfWorkflows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/// The stored workflow template has the revision number 1, and the sender has each access level on it.
@WebMvcTest(controllers = WorkflowTemplateController.class,
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.workflow\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
class WorkflowTemplateControllerTest {

	private static final String KEY = "a81f3c";

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	private static final String NEW_NAME = "{\"name\": \"Tickets Berlin\"}";

	/// 5 MB, the largest body of a workflow request.
	private static final int LARGEST_BODY_BYTES = 5_242_880;

	/// 256 KB, the largest body of a delete of more than 1 workflow template.
	private static final int LARGEST_DELETE_BYTES = 262_144;

	@MockitoBean
	ShareService shares;

	@MockitoBean
	UsernameLookup users;

	@MockitoBean
	SettingReader settings;

	@MockitoBean
	ResourceAccess access;

	@MockitoBean
	TenantDocuments tenantDocuments;

	@MockitoBean
	UsableConnectors connectors;

	@MockitoBean
	GlobalVariableFacts globalVariables;

	@MockitoBean
	TriggersOfWorkflows triggers;

	/// The slice loads each bean of the workflows, also a bean that creates an index at the start.
	@MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
	MongoTemplate mongo;

	@Autowired
	MockMvcTester mvc;

	@BeforeEach
	void storeTheWorkflowTemplateOfTheSender() {
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(SENDER, null, List.of()));
		WorkflowTemplateDocument stored = new WorkflowTemplateDocument(KEY, TenantId.SELF_HOST.value(), "user-1",
				"Tickets to CMDB", "tickets to cmdb", null, List.of(), new Document(), List.of(), new Document(),
				List.of(), List.of(), 1L);
		given(tenantDocuments.findOne(eq(WorkflowTemplateDocument.class), any())).willReturn(Optional.of(stored));
		given(access.accessCondition(any())).willReturn(new Criteria());
		given(access.accessCondition(any(), any())).willReturn(new Criteria());
		given(access.require(any(), any(), any())).willReturn(Optional.of(AccessLevel.ADMIN));
		given(access.levelOf(any(), any())).willReturn(Optional.of(AccessLevel.ADMIN));
	}

	@AfterEach
	void logOut() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void changeGivesRevisionRequiredWhenTheRequestHasNoIfMatch() {
		LoginRequests.assertProblem(change(null, MediaType.APPLICATION_JSON, NEW_NAME),
				HttpStatus.PRECONDITION_REQUIRED, "revision-required");
	}

	@Test
	void changeGivesRevisionRequiredWhenIfMatchIsForEachRevision() {
		LoginRequests.assertProblem(change("*", MediaType.APPLICATION_JSON, NEW_NAME),
				HttpStatus.PRECONDITION_REQUIRED, "revision-required");
	}

	/// The same `If-Match` with the strong `"1"` is the current revision number.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "W/\"1\"", "\"2\"", "\"0\"", "\"abc\"" })
	void changeGivesRevisionMismatchWhenIfMatchIsWeakOrAnotherRevision(String ifMatch) {
		LoginRequests.assertProblem(change(ifMatch, MediaType.APPLICATION_JSON, NEW_NAME),
				HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
	}

	@Test
	void changeGivesStatus415WhenTheMediaTypeIsNotJson() {
		LoginRequests.assertProblem(change("\"1\"", MediaType.TEXT_PLAIN, NEW_NAME),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	/// Spaces after the JSON object fill the body.
	@Test
	void changeGivesStatus413WhenTheBodyIs1ByteLargerThan5Mb() {
		String tooLarge = NEW_NAME + " ".repeat(LARGEST_BODY_BYTES + 1 - NEW_NAME.length());

		LoginRequests.assertProblem(change("\"1\"", MediaType.APPLICATION_JSON, tooLarge),
				HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "name", "{ \"name\": \"Tickets\", \"name\": \"Tickets\" }" })
	void changeGivesInvalidBodyWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String body) {
		LoginRequests.assertProblem(change("\"1\"", MediaType.APPLICATION_JSON, body), HttpStatus.BAD_REQUEST,
				"invalid-workflow-body");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectDeleteBodies")
	void deleteListGivesInvalidDeleteRequestWhenTheBodyDoesNotHave1To100Keys(String body) {
		LoginRequests.assertProblem(deleteList(MediaType.APPLICATION_JSON, body), HttpStatus.BAD_REQUEST,
				"invalid-delete-request");
	}

	static List<String> incorrectDeleteBodies() {
		String keys101 = IntStream.rangeClosed(1, 101)
			.mapToObj(number -> "\"key-" + number + "\"")
			.collect(Collectors.joining(", ", "{ \"keys\": [", "] }"));
		return List.of("{}", "{ \"keys\": [] }", keys101, "{ \"keys\": null }", "{ \"keys\": \"a81f3c\" }",
				"{ \"keys\": [ \"a81f3c\", 5 ] }", "{ \"keys\": [ \"a81f3c\" ], \"force\": true }");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[ \"a81f3c\" ]", "a81f3c", "{ \"keys\": [ \"a81f3c\" ], \"keys\": [ \"b2e907\" ] }" })
	void deleteListGivesInvalidBodyWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String body) {
		LoginRequests.assertProblem(deleteList(MediaType.APPLICATION_JSON, body), HttpStatus.BAD_REQUEST,
				"invalid-workflow-body");
	}

	@Test
	void deleteListGivesStatus415WhenTheMediaTypeIsNotJson() {
		LoginRequests.assertProblem(deleteList(MediaType.TEXT_PLAIN, WorkflowTemplateRequests.keysBody(KEY)),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	/// Spaces after the JSON object fill the body. Core reads the largest body and refuses only its content.
	@Test
	void deleteListGivesStatus413OnlyWhenTheBodyIsLargerThan256Kb() {
		String withoutAKey = "{\"keys\": []}";
		String largest = withoutAKey + " ".repeat(LARGEST_DELETE_BYTES - withoutAKey.length());

		LoginRequests.assertProblem(deleteList(MediaType.APPLICATION_JSON, largest), HttpStatus.BAD_REQUEST,
				"invalid-delete-request");
		LoginRequests.assertProblem(deleteList(MediaType.APPLICATION_JSON, largest + " "),
				HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
	}

	@Test
	void uploadGivesTheCodeOfEachRefusalWhenTheOldFileHasAnOldVersionOrAnIncorrectIndex() {
		ObjectNode withAnOldVersion = OldTemplateFiles.correct().put("version", "4.3");
		ObjectNode withAnIncorrectIndex = OldTemplateFiles.withSteps(OldTemplateFiles.method("0", "tickets.read"),
				OldTemplateFiles.method("1_0", "tickets.make"));

		MvcTestResult oldVersion = upload(withAnOldVersion);
		MvcTestResult incorrectIndex = upload(withAnIncorrectIndex);

		LoginRequests.assertProblem(oldVersion, HttpStatus.BAD_REQUEST, "unknown-template-format");
		assertThat(WorkflowRequests.fieldsOf(oldVersion)).doesNotContainKey("index");
		LoginRequests.assertProblem(incorrectIndex, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(WorkflowRequests.fieldsOf(incorrectIndex)).containsEntry("index", "1_0")
			.hasEntrySatisfying("detail", detail -> assertThat((String) detail).isNotBlank());
	}

	@Test
	void uploadGivesNullInTheFieldIndexWhenAStepOfTheOldFileHasNoIndex() {
		ObjectNode withoutAnIndex = OldTemplateFiles.method("0", "tickets.read");
		withoutAnIndex.remove("index");

		MvcTestResult upload = upload(OldTemplateFiles.withSteps(withoutAnIndex));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", null);
	}

	@Test
	void uploadCutsTheIndexTo100CharactersWhenTheOldFileHasALongerOne() {
		MvcTestResult upload = upload(
				OldTemplateFiles.withSteps(OldTemplateFiles.method("x".repeat(101), "tickets.read")));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", "x".repeat(100));
	}

	@Test
	void uploadNamesTheStepTheCauseAndTheRepairWhenAFieldBindingFillsAMethodWithoutABody() {
		MvcTestResult upload = upload(withAFieldBindingIntoAMethodWithoutABody("1_0", "Create ticket"));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "incomplete-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", "1_0")
			.containsEntry("step", "Create ticket")
			.containsEntry("detail", "This step has no body in the old template file, so the file is not complete. Make"
					+ " the template again in the earlier OpenCelium version, and upload the new file.");
	}

	@Test
	void uploadCutsTheIndexAndTheStepTo100CharactersWhenAMethodWithoutABodyHasLongerOnes() {
		MvcTestResult upload = upload(
				withAFieldBindingIntoAMethodWithoutABody("1_1" + "0".repeat(100), "x".repeat(101)));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "incomplete-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", "1_1" + "0".repeat(97))
			.containsEntry("step", "x".repeat(100));
	}

	private static ObjectNode withAFieldBindingIntoAMethodWithoutABody(String index, String label) {
		ObjectNode damaged = OldTemplateFiles.withoutABody(OldTemplateFiles.method(index, "tickets.create"))
			.put("color", "#9EC798")
			.put("label", label);
		return OldTemplateFiles.withFieldBindings(
				OldTemplateFiles.withSteps(OldTemplateFiles.method("0", "tickets.read").put("color", "#FFCFB5"),
						OldTemplateFiles.condition("1"), damaged),
				OldTemplateFiles.fieldBinding("#9EC798", "body.$.title"));
	}

	private MvcTestResult upload(ObjectNode file) {
		return mvc.post()
			.uri(WorkflowTemplateRequests.UPLOAD_PATH)
			.contentType(MediaType.APPLICATION_JSON)
			.content(file.toString().getBytes(StandardCharsets.UTF_8))
			.exchange();
	}

	private MvcTestResult change(@Nullable String ifMatch, MediaType mediaType, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.patch()
			.uri(WorkflowTemplateRequests.PATH + "/{key}", KEY)
			.contentType(mediaType)
			.content(body.getBytes(StandardCharsets.UTF_8));
		return (ifMatch == null ? request : request.header(HttpHeaders.IF_MATCH, ifMatch)).exchange();
	}

	private MvcTestResult deleteList(MediaType mediaType, String body) {
		return mvc.post()
			.uri(WorkflowTemplateRequests.DELETE_PATH)
			.contentType(mediaType)
			.content(body.getBytes(StandardCharsets.UTF_8))
			.exchange();
	}

}
