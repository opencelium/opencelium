package io.opencelium.core.workflow.template;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class WorkflowTemplateUploadRefusalIntegrationTest {

	private static final String INVALID = "invalid-workflow-template";

	private static final String UNKNOWN_FORMAT = "unknown-template-format";

	private static final String TOO_LARGE = "body-too-large";

	private static final String NAME = "Tickets to CMDB";

	/// 10 MB, the largest template file.
	private static final int LARGEST_FILE_BYTES = 10_485_760;

	/// 15 MB. A document of MongoDB has 16 MB or less, and core leaves 1 MB for the later ACL entries.
	private static final int LARGEST_DRAFT_BYTES = 15_728_640;

	private static final String FILL = "FILL";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateUploadRefusalIntegrationTest.class, () -> dataDir);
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
	StepBeforeTheBody lateBody;

	@AfterEach
	void removeTheStep() {
		lateBody.clear();
	}

	@Test
	void uploadNamesThe2ErrorsAndKeepsNothingWhenAPlaceHasNoNodeAndAReferenceNamesAnUnknownNode() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = WorkflowFixture.withASequence();
		WorkflowFixture.setRequestBody(workflow, "notify_1", "\"{#createCI_9.rs.body.$.id}\"");

		MvcTestResult upload = upload(sender,
				WorkflowTemplateRequests.file(NAME, Map.of("ticketSystem", "Jira"), workflow));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(upload))
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple(null, "/connectors/ticketSystem", "place-without-node"),
					tuple("notify_1", "/draft/nodes/notify_1/request/body", "reference-unknown-node"));
		assertThat(errorsOf(upload)).extracting(error -> (String) error.get("message"))
			.allSatisfy(message -> assertThat(message).isNotBlank())
			.doesNotHaveDuplicates();
		assertKeepsNothing(sender);
	}

	/// The check endpoint examines a workflow with the rules of a save.
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectDrafts")
	void uploadGivesTheErrorsOfTheCheckEndpointAndKeepsNothingWhenTheDraftIsIncorrect(String rule,
			ObjectNode workflow) {
		LoggedInUser sender = aMember();

		MvcTestResult check = WorkflowRequests.check(mvc, sender.sessionJwt(), workflow.toString());
		MvcTestResult upload = upload(sender, WorkflowTemplateRequests.file(NAME, Map.of(), workflow));

		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").isNotEmpty();
		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(upload)).as("the errors of the upload").isEqualTo(errorsOf(check));
		assertKeepsNothing(sender);
	}

	/// 1 incorrect draft for each group of rules of a save that needs no connector and no global variable.
	static Stream<Arguments> incorrectDrafts() {
		ObjectNode withoutAnEntry = WorkflowFixture.withASequence();
		((ArrayNode) withoutAnEntry.at("/draft/order")).remove(2);
		ObjectNode readsALaterNode = WorkflowFixture.withASequence();
		WorkflowFixture.setRequestBody(readsALaterNode, "getTickets_1", "\"{#notify_1.rs.body.$.id}\"");
		return Stream.of(arguments("the fields of a node", withARequest("\"colour\": \"red\"")),
				arguments("the order", withoutAnEntry), arguments("the references", readsALaterNode),
				arguments("the parameters of the URL", withARequest("\"request\": { \"path\": { \"id\": 5 } }")),
				arguments("a clear-text credential",
						withARequest("\"request\": { \"header\": { \"Authorization\": \"Bearer abc\" } }")),
				arguments("the expressions",
						withARequest("\"request\": { \"body\": { \"$oc_expr\": \"{#webhook.body.$.limit} = 5\" } }")),
				arguments("the scripts",
						withARequest("\"request\": { \"body\": { \"$oc_script\": { \"code\": \"const y = ;\" } } }")),
				arguments("the split of a list", withARequest("\"split\": { \"list\": \"$.tickets\", \"size\": 5 }")),
				arguments("the digits of a number",
						withARequest("\"request\": { \"body\": " + "7".repeat(35) + " }")),
				arguments("the levels of the draft",
						withARequest("\"request\": { \"body\": " + "[".repeat(100) + "]".repeat(100) + " }")));
	}

	@Test
	void uploadNamesTheFieldAndKeepsNothingWhenTheFileHasAnUnknownField() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, aFile().put("owner", LoginRequests.usernameOf(mongo, sender)));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(errorsOf(upload)).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("/owner", "unknown-field"));
		assertKeepsNothing(sender);
	}

	/// A later form of the file can have other fields, so the format comes before the errors of a field.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "2", "0", "\"1\"", "null", "true" })
	void uploadGivesUnknownTemplateFormatAndKeepsNothingWhenTheFormatIsNotTheNumber1(String format) {
		LoggedInUser sender = aMember();
		String correct = aFile().toString();
		String withAnotherField = aFile().put("steps", 5).toString();

		for (String file : List.of(correct, withAnotherField)) {
			MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(),
					file.replace("\"format\":1", "\"format\":" + format));

			LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, UNKNOWN_FORMAT);
		}
		assertKeepsNothing(sender);
	}

	@Test
	void uploadGivesUnknownTemplateFormatAndKeepsNothingWhenTheFileHasNoFormat() {
		LoggedInUser sender = aMember();
		ObjectNode file = aFile();
		file.remove("format");

		LoginRequests.assertProblem(upload(sender, file), HttpStatus.BAD_REQUEST, UNKNOWN_FORMAT);
		LoginRequests.assertProblem(WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), "{}"),
				HttpStatus.BAD_REQUEST, UNKNOWN_FORMAT);
		assertKeepsNothing(sender);
	}

	@Test
	void uploadGivesNameInUseAndKeeps1WorkflowTemplateWhenTheSenderHasTheNameAlsoInOtherCase() {
		LoggedInUser sender = aMember();
		WorkflowTemplateRequests.keyOf(upload(sender, aFile()));

		for (String name : List.of(NAME, "TICKETS TO CMDB", "tickets to cmdb")) {
			LoginRequests.assertProblem(upload(sender, aFile().put("name", name)), HttpStatus.CONFLICT,
					"workflow-template-name-in-use");
		}
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isEqualTo(1);
	}

	@Test
	void uploadGivesAccessDeniedAndKeepsNothingWhenTheSenderHasNoRole() {
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		LoginRequests.assertProblem(upload(sender, aFile()), HttpStatus.FORBIDDEN, "access-denied");
		assertKeepsNothing(sender);
	}

	@Test
	void uploadRefusesTheBodyAndKeepsNothingWhenItIsNoJsonObjectOrRepeatsAKeyOrHasAnotherMediaType() {
		LoggedInUser sender = aMember();
		String file = aFile().toString();
		String withAKey2Times = file.replace("\"format\":1", "\"format\":1,\"format\":1");

		for (String body : List.of("[]", "template", withAKey2Times)) {
			LoginRequests.assertProblem(WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), body),
					HttpStatus.BAD_REQUEST, "invalid-workflow-body");
		}
		LoginRequests.assertProblem(WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), "text/plain", file),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertKeepsNothing(sender);
	}

	/// The largest file has the form of a download, so its content also has exactly 10 MB. MockMvc adds no
	/// `Content-Length` to a request with `Transfer-Encoding`, so core knows the size of such a body only after the read.
	@ParameterizedTest(name = "with the header {0}")
	@ValueSource(strings = { HttpHeaders.CONTENT_LENGTH, HttpHeaders.TRANSFER_ENCODING })
	void uploadGivesStatus413AndKeepsNothingOnlyWhenTheFileIsLargerThan10Mb(String header) {
		LoggedInUser sender = aMember();
		String largest = filledTo10Mb(aFileToFill());

		MvcTestResult tooLarge = uploadWithHeader(sender, header, largest + " ");

		LoginRequests.assertProblem(tooLarge, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertKeepsNothing(sender);
		WorkflowTemplateRequests.keyOf(uploadWithHeader(sender, header, largest));
	}

	/// The download of a workflow template without a description has the field with `null`, so it is larger than this file.
	@Test
	void uploadGivesStatus413AndKeepsNothingWhenTheFileHas10MbAndOnlyItsDownloadIsLarger() {
		LoggedInUser sender = aMember();
		ObjectNode withoutADescription = aFileToFill();
		withoutADescription.remove("description");

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(),
				filledTo10Mb(withoutADescription));

		LoginRequests.assertProblem(upload, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertKeepsNothing(sender);
	}

	/// The database also writes the index of each number of a list, so a file of 3 MB needs more than 16 MB there.
	@Test
	void uploadGivesStatus413AndKeepsNothingWhenOnlyTheDraftIsTooLargeForTheDatabase() {
		LoggedInUser sender = aMember();
		String file = aFileToFill().toString().replace("\"" + FILL + "\"", numbers(1_500_000));

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file);

		LoginRequests.assertProblem(upload, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertKeepsNothing(sender);
	}

	/// The draft leaves a little more than 1 MB of the document free, and the 5,000 places need more than 1.5 MB.
	@Test
	void uploadGivesStatus413AndKeepsNothingWhenOnlyThePlacesMakeTheDocumentTooLargeForTheDatabase() {
		LoggedInUser sender = aMember();
		Map<String, String> invokersByPlace = new LinkedHashMap<>();
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int number = 1; number <= 5_000; number++) {
			invokersByPlace.put("place_" + number, "\u20ac".repeat(100));
			nodes.put("getTickets_" + number, """
					{ "type": "operation", "connector": "place_%d", "method": "GET", "url": "{url}/tickets" }
					""".formatted(number));
		}
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "numbers": %s, "text": "%s" } } }
				""".formatted(numbers(900_000), FILL));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		int draftBytes = new RawBsonDocument(Document.parse(workflow.get("draft").toString()), new DocumentCodec())
			.getByteLength();
		String file = WorkflowTemplateRequests.file(NAME, invokersByPlace, workflow)
			.toString()
			.replace(FILL, "x".repeat(LARGEST_DRAFT_BYTES - 1_000 - draftBytes));
		assertThat(file.getBytes(StandardCharsets.UTF_8).length).as("the size of the file")
			.isLessThan(LARGEST_FILE_BYTES);

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file);

		LoginRequests.assertProblem(upload, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertKeepsNothing(sender);
	}

	/// The list waits 5 seconds for the end of the upload, whose body arrives only after the response of the list.
	@Test
	void listGivesWorkflowsBusyWhenAnUploadOfTheSameUserDoesNotEnd() {
		LoggedInUser sender = aMember();
		AtomicReference<MvcTestResult> list = new AtomicReference<>();
		lateBody.set(() -> list.set(WorkflowRequests.list(mvc, sender.sessionJwt())));

		MvcTestResult upload = upload(sender, aFile());

		WorkflowTemplateRequests.keyOf(upload);
		LoginRequests.assertProblem(list.get(), HttpStatus.SERVICE_UNAVAILABLE, "workflows-busy");
	}

	/// The same request passes after the unlock, so only the lock refuses it.
	@Test
	void uploadGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLocked() {
		LoggedInUser sender = aMember();
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, "{\"locked\": true}");

		MvcTestResult whileLocked = upload(sender, aFile());

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, "access-denied");
		assertKeepsNothing(sender);
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, "{\"locked\": false}");
		WorkflowTemplateRequests.keyOf(upload(sender, aFile()));
	}

	@Test
	void uploadGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeleted() {
		LoggedInUser sender = aMember();
		UserRequests.deleteAsTheDefaultAdmin(mvc, sender);

		MvcTestResult upload = upload(sender, aFile());

		LoginRequests.assertUnauthorized(upload);
		assertKeepsNothing(sender);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private MvcTestResult upload(LoggedInUser sender, ObjectNode file) {
		return WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());
	}

	private MvcTestResult uploadWithHeader(LoggedInUser sender, String header, String body) {
		return mvc.post()
			.uri(WorkflowTemplateRequests.UPLOAD_PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.sessionJwt())
			.header(header, HttpHeaders.CONTENT_LENGTH.equals(header) ? body.length() : "chunked")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();
	}

	private static ObjectNode aFile() {
		return WorkflowTemplateRequests.file(NAME, Map.of(), WorkflowFixture.withASequence());
	}

	private static ObjectNode aFileToFill() {
		return WorkflowTemplateRequests.file(NAME, Map.of(),
				withARequest("\"request\": { \"body\": \"" + FILL + "\" }"));
	}

	private static String filledTo10Mb(ObjectNode fileToFill) {
		String file = fileToFill.toString();
		return file.replace(FILL, "x".repeat(LARGEST_FILE_BYTES - (file.length() - FILL.length())));
	}

	/// A workflow with 1 raw request, which has the field as the last one.
	private static ObjectNode withARequest(String field) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets", %s }
				""".formatted(field));
	}

	private static String numbers(int count) {
		return "[" + "1,".repeat(count - 1) + "1]";
	}

	private void assertKeepsNothing(LoggedInUser sender) {
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

}
