package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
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
import io.opencelium.core.testsupport.fixture.StopScripts;

import static org.assertj.core.api.Assertions.assertThat;

/// An operator can set these levels to follow a request. The web layer of Spring writes the full body of a response
/// only at the level TRACE.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LegacyTemplateLogTest {

	private static final Map<String, LogLevel> LEVELS = Map.of("org.springframework.web", LogLevel.TRACE,
			"org.springframework.data.mongodb", LogLevel.DEBUG, "io.opencelium", LogLevel.DEBUG);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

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
	void uploadShowsNoValueOfTheFileInTheLogWhenCoreKeepsAndRefusesAnOldFile(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult upload = upload(owner, anOldFileWithTheMarker());
		MvcTestResult withANameInUse = upload(owner, anOldFileWithTheMarker());
		MvcTestResult withAnOldVersion = upload(owner, anOldFileWithTheMarker().put("version", "4.3-" + marker));
		MvcTestResult withALongName = upload(owner, anOldFileWithTheMarker().put("name", marker.repeat(3)));
		MvcTestResult withAnIncorrectIndex = upload(owner,
				OldTemplateFiles.withSteps(OldTemplateFiles.method(marker, marker)).put("name", marker));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED).bodyText().contains(marker);
		LoginRequests.assertProblem(withANameInUse, HttpStatus.CONFLICT, "workflow-template-name-in-use");
		LoginRequests.assertProblem(withAnOldVersion, HttpStatus.BAD_REQUEST, "unknown-template-format");
		LoginRequests.assertProblem(withALongName, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		for (MvcTestResult refused : List.of(withANameInUse, withAnOldVersion, withALongName)) {
			assertThat(refused).bodyText().as("the refused upload").doesNotContain(marker);
		}
		LoginRequests.assertProblem(withAnIncorrectIndex, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(withAnIncorrectIndex).bodyText().as("the refusal with the index").contains(marker);
		// Core stores the name also in lower case.
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	/// The marker is in each part that the converter keeps, removes or replaces with a stop script.
	@Test
	void uploadShowsNoValueOfARequestInTheLogWhenCoreConvertsItAndRefusesAFieldBinding(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode method = OldTemplateFiles.withFields(OldTemplateFiles.withHeader(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("0", "tickets.read"),
						"{url}/" + marker + "?state=" + marker + "&page" + marker + "=@{" + marker + "}"),
				"{ \"Authorization\": \"Basic " + marker + "\", \"X-Note\": \"" + marker + "\" }"),
				"{ \"" + marker + "\": \"" + marker + "\", \"params\": { \"$oc_" + marker + "\": 5 } }");
		ObjectNode file = OldTemplateFiles.withFieldBindings(OldTemplateFiles.withSteps(method.put("color", "#9EC798")),
				OldTemplateFiles.fieldBinding("#9EC798", "body.$." + marker, "RESULT_VAR = '" + marker + "';"));

		MvcTestResult upload = upload(owner, file);
		MvcTestResult refused = upload(owner, OldTemplateFiles.withFieldBindings(file.deepCopy(),
				OldTemplateFiles.fieldBinding(marker, "body.$." + marker, marker)));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		assertThat(upload).bodyJson().extractingPath("$.draft.nodes.tickets_read_1.request.query.state")
			.as("the value in the response")
			.isEqualTo(marker);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(refused).bodyText().as("the refused upload").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	@Test
	void uploadShowsNoValueOfAReferenceInTheLogWhenCoreConvertsItAndRefusesAFileThatGrowsTooLarge(
			CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode reader = OldTemplateFiles.withFields(OldTemplateFiles.method("1_0", "objects.make"), """
				{ "id": "#FFCFB5.(response).body.$.<marker>", "title": "${<marker>:string}",
				  "limit": "{{global.<marker>.max}}", "state": "#00AA11.(response).body.$.<marker>" }"""
			.replace("<marker>", marker));
		ObjectNode file = OldTemplateFiles.withSteps(
				OldTemplateFiles.method("0", "tickets.read").put("color", "#FFCFB5"),
				OldTemplateFiles.loopOver("1", "i", "#FFCFB5.(response).body.$." + marker + "[]"), reader);

		MvcTestResult upload = upload(owner, file);
		MvcTestResult tooLarge = upload(owner,
				OldTemplateFiles.withAScriptForManyFields(250, marker + "x".repeat(60_000)));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		assertThat(upload).bodyJson().extractingPath("$.draft.nodes.objects_make_1.request.body.id")
			.as("the reference in the response")
			.isEqualTo("{#tickets_read_1.rs.body.$." + marker + "}");
		LoginRequests.assertProblem(tooLarge, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(tooLarge).bodyText().as("the refused upload").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	@Test
	void uploadShowsNoValueOfAFieldBindingInTheLogWhenCoreCopiesItsReferenceAndRefusesAMethodWithoutABody(
			CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode binding = OldTemplateFiles.fieldBindingFrom(List.of("#FFCFB5.(response).body.$." + marker),
				"#9EC798", "body.$." + marker, OldTemplateFiles.COPY);
		ObjectNode method = OldTemplateFiles.withFields(
				OldTemplateFiles.method("1", "objects.make").put("color", "#9EC798"),
				"{ \"" + marker + "\": \"New\" }");
		ObjectNode damaged = OldTemplateFiles.withoutABody(OldTemplateFiles.method("1", marker))
			.put("color", "#9EC798")
			.put("label", marker);

		MvcTestResult upload = upload(owner,
				OldTemplateFiles.withFieldBindings(OldTemplateFiles.withSteps(theRead(), method), binding));
		MvcTestResult refused = upload(owner,
				OldTemplateFiles.withFieldBindings(OldTemplateFiles.withSteps(theRead(), damaged), binding));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		assertThat(upload).bodyJson().extractingPath("$.draft.nodes.objects_make_1.request.body." + marker)
			.as("the reference in the response")
			.isEqualTo("{#tickets_read_1.rs.body.$." + marker + "}");
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "incomplete-old-template");
		assertThat(refused).bodyText().as("the refusal with the step").contains(marker);
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	/// The second condition has no rule, and a save refuses the third one. Each of the 2 gets a stop script.
	@Test
	void uploadShowsNoTextOfAConditionInTheLogWhenCoreConvertsItOrPutsAStopScriptInItsPlace(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String reference = "{%#FFCFB5.(response).body.$." + marker + "%}";

		MvcTestResult upload = upload(owner,
				OldTemplateFiles.withSteps(theRead(),
						OldTemplateFiles.condition("1", reference + " AllowList '" + marker + "%,new'"),
						OldTemplateFiles.condition("2", reference + " > current_date('" + marker + "')"),
						OldTemplateFiles.condition("3", reference + " RegExp '(?=" + marker + ")'")));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		assertThat(upload).bodyJson().extractingPath("$.draft.nodes.if_1.condition")
			.as("the condition in the response")
			.isEqualTo("(<reference> like '<marker>*') || (<reference> like 'new')"
				.replace("<reference>", "{#tickets_read_1.rs.body.$." + marker + "}")
				.replace("<marker>", marker));
		List<String> codes = JsonPath.read(LoginRequests.bodyOf(upload), "$.draft.nodes[*].condition.$oc_script.code");
		assertThat(codes).as("the stop scripts in the response").hasSize(2).allMatch(code -> code.contains(marker));
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	@Test
	void uploadShowsNoTextOfAScriptInTheLogWhenCoreConvertsItOrPutsAStopScriptInItsPlace(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> references = List.of("#FFCFB5.(response).body.$." + marker);
		ObjectNode method = OldTemplateFiles.withFields(
				OldTemplateFiles.method("1", "objects.make").put("color", "#9EC798"),
				"{ \"title\": \"a\", \"kind\": \"b\", \"note\": \"c\" }");

		MvcTestResult upload = upload(owner,
				OldTemplateFiles.withFieldBindings(OldTemplateFiles.withSteps(theRead(), method),
						OldTemplateFiles.fieldBindingFrom(references, "#9EC798", "body.$.title",
								"RESULT_VAR = VAR_0 + '" + marker + "';"),
						OldTemplateFiles.fieldBindingFrom(references, "#9EC798", "body.$.kind",
								"RESULT_VAR = '" + marker + ";"),
						OldTemplateFiles.withLanguage(OldTemplateFiles.fieldBindingFrom(references, "#9EC798",
								"body.$.note", "RESULT_VAR = '" + marker + "'"), "python3")));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		String body = "$.draft.nodes.objects_make_1.request.body";
		assertThat(upload).bodyJson().extractingPath(body + ".title.$oc_script")
			.as("the converted script in the response")
			.isEqualTo(Map.of("inputs", Map.of("VAR_0", "{#tickets_read_1.rs.body.$." + marker + "}"), "code",
					"var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + '<marker>';\nreturn RESULT_VAR;"
						.replace("<marker>", marker)));
		for (String field : List.of(".kind", ".note")) {
			assertThat(upload).bodyJson().extractingPath(body + field + ".$oc_script.code").asString()
				.as("the stop script at %s", field)
				.contains("// RESULT_VAR = '" + marker, "throw new Error('Not converted: ");
		}
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	/// An HTTP request has no connector, so the use of the workflow template needs none.
	@Test
	void theMissingHeaderIsInEachStopScriptButItsValueIsInNoResponseAndInNoLogLineWhenTheCredentialIsTyped(
			CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode file = OldTemplateFiles.withSteps(OldTemplateFiles.withHeader(
				OldTemplateFiles.httpRequest("0", "notify"), "{ \"Authorization\": \"Basic " + marker + "\" }"));

		MvcTestResult upload = upload(owner, file);
		String key = WorkflowTemplateRequests.keyOf(upload);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult change = WorkflowTemplateRequests.change(mvc, owner.sessionJwt(), key, "\"1\"",
				"{ \"description\": \"New\" }");
		MvcTestResult download = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key);
		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), key,
				WorkflowTemplateRequests.useBody("Notify", Map.of()).toString());
		MvcTestResult workflow = WorkflowRequests.read(mvc, owner.sessionJwt(), WorkflowRequests.keyOf(use));

		for (MvcTestResult response : List.of(upload, read, change, download, use, workflow)) {
			assertThat(response).hasStatus2xxSuccessful()
				.bodyJson()
				.extractingPath("$.draft.nodes.script_1.code")
				.isEqualTo("// Missing in notify_1: /request/header/Authorization\n"
						+ StopScripts.lastLine("credential"));
			assertThat(response).bodyText().doesNotContain(marker);
		}
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(marker);
	}

	private static ObjectNode theRead() {
		return OldTemplateFiles.method("0", "tickets.read").put("color", "#FFCFB5");
	}

	private ObjectNode anOldFileWithTheMarker() {
		ObjectNode method = withTheMarker(OldTemplateFiles.method("0", marker)).put("jump", marker);
		((ObjectNode) method.get("connector")).put("invoker", marker);
		return OldTemplateFiles
			.withSteps(method, OldTemplateFiles.condition("1").put("expression", marker),
					withTheMarker(OldTemplateFiles.webhook("1_0", marker)),
					OldTemplateFiles.loop("2").put("expression", marker))
			.put("name", marker)
			.put("description", marker)
			.put("link", marker);
	}

	private ObjectNode withTheMarker(ObjectNode method) {
		method.put("label", marker);
		ObjectNode request = (ObjectNode) method.get("request");
		((ObjectNode) request.get("header")).put("X-Api-Key", marker);
		((ObjectNode) request.at("/body/fields")).put("text", marker);
		((ObjectNode) method.at("/response/success/body/fields")).put("text", marker);
		return method;
	}

	private MvcTestResult upload(LoggedInUser sender, ObjectNode file) {
		return WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());
	}

}
