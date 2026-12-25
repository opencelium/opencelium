package io.opencelium.core.invoker.edit;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner changes 1 operation with {@code PUT /api/invokers/{key}/operations/{id}}, or some parts with
 * {@code PATCH /api/invokers/{key}}, without the full invoker. Each change needs the header {@code If-Match} with the
 * revision number of the read, and the invoker that results gets the check of an upload.
 * <p>
 * The change of 1 operation takes the JSON form of the operation, as the read gives it, and replaces only that
 * operation: the response has the status code 200, the JSON form of the changed operation and the next revision number
 * in the header {@code ETag}, and each other part of the invoker stays. A body with another operation ID gets 400 and
 * {@code operation-id-mismatch}. An operation ID that no operation has, also the ID of an authentication step, gets 404
 * and {@code operation-not-found}. A body whose media type is not {@code application/json} gets 415 and
 * {@code unsupported-media-type}. An error of the check names the JSONPath of the part in the full invoker.
 * <p>
 * A {@code PATCH} body has some of the name, the description, the hint, the license text and the tags, with the media
 * type {@code application/merge-patch+json} or {@code application/json}. Only the parts of the body change, the tags of
 * the body replace all the tags, and {@code null} removes an optional part. The response has the status code 200, the
 * JSON form of the changed invoker without the field {@code icon} of a read, and the next revision number. {@code null}
 * for the name, another field, and a body that is not a JSON object get 400 and {@code invalid-change-body}; another
 * media type gets 415 and {@code unsupported-media-type}; the name of another invoker of the owner, not case-sensitive,
 * gets 409 and {@code invoker-name-in-use}.
 * <p>
 * Without {@code If-Match}, or with {@code *}, a change gets 428 and {@code revision-required}; with the revision number
 * of a read before another change, 412 and {@code revision-mismatch}, also when the body breaks a rule of its change. A
 * change by an OpenCelium user without an access level on the invoker gets the same response as an invoker key that no
 * invoker has, 404 and {@code invoker-not-found}, also without {@code If-Match}. Each refused change keeps nothing, and
 * no log line shows a value of the body.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerPartChangeIntegrationTest {

	private static final String COLLECTION = "invokers";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerPartChangeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/**
	 * The invoker has 4 operations, config items, an authentication step, a description, a hint, a license text and
	 * tags. The change of the second operation leaves each of them as it is.
	 */
	@Test
	void changeOperationGivesTheChangedOperationAndTheNextEtagAndKeepsEachOtherPartWhenTheOwnerChangesOneOperation()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.upload(mvc, owner, "every-part.xml", InvokerFiles.eachPart(""));
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		assertThat(operation.get("id").asString()).as("the ID of the second operation").isEqualTo("addNote");
		operation.put("name", "Add an internal note").put("description", "Adds a note that only the agents see.");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "addNote", read.etag(),
				operation.toString());

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly("\"2\"");
		JSONAssert.assertEquals(operation.toString(), LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		InvokerChanges.Read after = InvokerChanges.read(mvc, owner, key);
		assertThat(after.etag()).as("the header ETag of the next read").isEqualTo("\"2\"");
		JSONAssert.assertEquals(withOperation(read.body(), 1, operation), after.body(), JSONCompareMode.STRICT);
	}

	/** The ID of the other operation of the invoker and a new ID both change the ID of the operation of the path. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "getTicket", "closeTicket" })
	void changeOperationGivesOperationIdMismatchAndKeepsNothingWhenTheBodyHasAnotherOperationId(String id)
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.put("id", id);

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "operation-id-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void changeOperationGivesOperationNotFoundAndKeepsNothingWhenNoOperationHasTheId() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.put("id", "closeTicket");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "closeTicket",
				read.etag(), operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "operation-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The authentication changes only with the full invoker, so its step {@code login} is no operation to change. */
	@Test
	void changeOperationGivesOperationNotFoundAndKeepsNothingWhenTheIdIsTheIdOfAnAuthenticationStep()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.upload(mvc, owner, "every-part.xml", InvokerFiles.eachPart(""));
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode step = (ObjectNode) InvokerChanges.jsonOf(read.body()).at("/authentication/0").deepCopy();
		assertThat(step.get("id").asString()).as("the ID of the authentication step").isEqualTo("login");
		step.put("name", "Log in again");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "login", read.etag(),
				step.toString());

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "operation-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * The changed operation is the second operation of the invoker, so the JSONPath of the error starts at the array
	 * {@code operations} of the full invoker, not at the body. Each error has only its JSONPath, its code and its
	 * message.
	 */
	@Test
	void changeOperationGivesInvalidInvokerWithTheJsonPathInTheFullInvokerAndKeepsNothingWhenTheOperationBreaksTheCheck()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		((ObjectNode) operation.get("request")).put("method", "FETCH");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(change), "$.errors");
		assertThat(errors).as("the errors")
			.contains(error("$.operations[1].request.method", CheckErrorCode.INVALID_VALUE));
		assertThat(errors).as("the fields of each error")
			.allSatisfy(item -> assertThat(item).containsOnlyKeys("path", "code", "message"));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * An invoker that core stored before the check had a rule can break that rule. It stays readable. The next change
	 * examines the full invoker, so it names the header, also when it changes another operation.
	 */
	@Test
	void changeOperationGivesInvalidInvokerAndTheReadStaysWhenAnotherOperationOfTheStoredInvokerHasAnIncorrectHeader()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		storeHeaderName(key, "X Team");
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.put("name", "Create a new ticket");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), operation.toString());

		assertThat(JsonPath.<String>read(read.body(), "$.operations[0].request.headers[0].name"))
			.as("the header name of the read").isEqualTo("X Team");
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(change), "$.errors"))
			.as("the errors")
			.containsExactly(error("$.operations[0].request.headers[0].name", CheckErrorCode.INVALID_HEADER_NAME));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** A body without an ID gives no other ID: the operation of the result has no ID, and the check names it. */
	@Test
	void changeOperationGivesInvalidInvokerWithTheJsonPathOfTheIdAndKeepsNothingWhenTheBodyHasNoId()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.remove("id");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(change), "$.errors[*].path"))
			.as("the JSONPaths of the errors").contains("$.operations[1].id");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@ParameterizedTest(name = "{0}")
	@NullSource
	@ValueSource(strings = "*")
	void changeOperationGivesRevisionRequiredAndKeepsNothingWhenIfMatchIsMissingOrAStar(String ifMatch)
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.put("name", "Open a ticket");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket", ifMatch,
				operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void changeOperationGivesRevisionMismatchAndKeepsTheFirstChangeWhenASecondChangeSendsTheRevisionOfTheSameRead()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode first = operation(read.body(), 1);
		first.put("name", "Open a ticket");
		assertThat(InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket", read.etag(),
				first.toString())).as("the first change").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);
		ObjectNode second = operation(read.body(), 1);
		second.put("name", "File a ticket");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), second.toString());

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
		assertThat(JsonPath.<String>read(afterTheFirst.body(), "$.operations[1].name")).as("the kept name")
			.isEqualTo("Open a ticket");
	}

	/**
	 * A change of the full invoker comes after the read. Core examines the revision number before the body, so the body
	 * error does not show.
	 */
	@Test
	void changeOperationGivesRevisionMismatchWhenTheRevisionIsOldAndTheBodyHasAnotherOperationId()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "The first change."))).as("the first change").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.put("id", "getTicket");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
	}

	/** The body is a valid JSON form of the operation, so only the media type refuses the change. */
	@Test
	void changeOperationGivesUnsupportedMediaTypeAndKeepsNothingWhenTheMediaTypeIsNotJson() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode operation = operation(read.body(), 1);
		operation.put("name", "Open a ticket");

		MvcTestResult change = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "createTicket",
				read.etag(), MediaType.TEXT_PLAIN, operation.toString());

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * The test compares the change of the invoker of another owner with a change of the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte. Core examines the access before the header
	 * {@code If-Match}, so a change without the header gets 404 too, and not 428.
	 */
	@ParameterizedTest(name = "with If-Match: {0}")
	@ValueSource(booleans = { true, false })
	void changeOperationGivesTheResponseOfAnUnknownKeyAndChangesNothingWhenAnotherUserChangesAnOperation(
			boolean withIfMatch) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String ifMatch = withIfMatch ? read.etag() : null;
		ObjectNode operation = operation(read.body(), 1);
		operation.put("name", "A change of another OpenCelium user");

		MvcTestResult changeOfAnother = InvokerRequests.changeOperation(mvc, other.sessionJwt(), key, "createTicket",
				ifMatch, operation.toString());

		LoginRequests.assertProblem(changeOfAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
		removeDirectly(key);
		MvcTestResult changeOfUnknown = InvokerRequests.changeOperation(mvc, other.sessionJwt(), key, "createTicket",
				ifMatch, operation.toString());
		LoginRequests.assertProblem(changeOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(changeOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(changeOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
	}

	/** The marker stands in the value of a header, the place of a credential, in a refused and in a kept change. */
	@Test
	void changeOperationLogsNoValueOfTheBodyWhenTheChangeIsRefusedAndWhenItIsKept(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String marker = InvokerFiles.marker();
		ObjectNode operation = operation(read.body(), 0);
		((ObjectNode) operation.at("/request/headers/0")).put("value", marker);
		ObjectNode broken = operation.deepCopy();
		((ObjectNode) broken.get("request")).put("method", "FETCH");

		MvcTestResult refused = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "getTicket",
				read.etag(), broken.toString());
		MvcTestResult kept = InvokerRequests.changeOperation(mvc, owner.sessionJwt(), key, "getTicket", read.etag(),
				operation.toString());

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(LoginRequests.bodyOf(refused)).as("the error response").doesNotContain(marker);
		assertThat(kept).as("the kept change").hasStatusOk();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * The body gives a new name, removes the description with {@code null}, and gives 1 tag. The hint and the license
	 * text are not in the body, so they stay, and the 2 tags of the invoker become the 1 tag of the body.
	 */
	@Test
	void patchGivesTheChangedInvokerAndTheNextEtagWhenTheOwnerChangesTheNameRemovesTheDescriptionAndReplacesTheTags()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.upload(mvc, owner, "every-part.xml", InvokerFiles.eachPart(""));
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode expected = InvokerChanges.jsonOf(read.body());
		assertThat(expected.has("description")).as("the description before the change").isTrue();
		expected.remove("description");
		expected.put("name", "Help Desk");
		expected.putArray("tags").add("crm");

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				"{\"name\": \"Help Desk\", \"description\": null, \"tags\": [\"crm\"]}");

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly("\"2\"");
		JSONAssert.assertEquals(InvokerChanges.withoutIcon(expected.toString()), LoginRequests.bodyOf(change),
				JSONCompareMode.STRICT);
		InvokerChanges.Read after = InvokerChanges.read(mvc, owner, key);
		assertThat(after.etag()).as("the header ETag of the next read").isEqualTo("\"2\"");
		JSONAssert.assertEquals(expected.toString(), after.body(), JSONCompareMode.STRICT);
	}

	/** Many HTTP clients send {@code application/json} by default, so a {@code PATCH} body can have it too. */
	@Test
	void patchGivesTheNewPartsWhenTheInvokerHasNoneOfThemAndTheMediaTypeIsJson() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode expected = InvokerChanges.jsonOf(read.body());
		expected.put("description", "The tickets of the help desk.").put("hint", "Ask the owner.").put("license", "MIT");
		expected.putArray("tags").add("crm").add("tickets");

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				MediaType.APPLICATION_JSON, "{\"description\": \"The tickets of the help desk.\", \"hint\": \"Ask the"
						+ " owner.\", \"license\": \"MIT\", \"tags\": [\"crm\", \"tickets\"]}");

		assertThat(change).as("the change").hasStatusOk();
		JSONAssert.assertEquals(InvokerChanges.withoutIcon(expected.toString()), LoginRequests.bodyOf(change),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected.toString(), InvokerChanges.read(mvc, owner, key).body(),
				JSONCompareMode.STRICT);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"name\": null}", "{\"name\": null, \"hint\": \"Ask the owner.\"}" })
	void patchGivesInvalidChangeBodyAndKeepsNothingWhenTheBodyGivesNullForTheName(String body) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(), body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-change-body");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The operations and the config items change only with the full invoker, also next to a part of the scope. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"operations\": []}", "{\"description\": \"A desk.\", \"config\": []}" })
	void patchGivesInvalidChangeBodyAndKeepsNothingWhenTheBodyHasAnotherField(String body) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(), body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-change-body");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[1, 2]", "not JSON" })
	void patchGivesInvalidChangeBodyAndKeepsNothingWhenTheBodyIsNotAJsonObject(String body) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(), body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-change-body");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The body is a valid merge patch, so only the media type refuses the change; a JSON patch is another format. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "text/plain", "application/json-patch+json" })
	void patchGivesUnsupportedMediaTypeAndKeepsNothingWhenTheMediaTypeIsNotAMergePatchOrJson(String mediaType)
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				MediaType.parseMediaType(mediaType), "{\"description\": \"The tickets of the help desk.\"}");

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@ParameterizedTest(name = "{0}")
	@NullSource
	@ValueSource(strings = "*")
	void patchGivesRevisionRequiredAndKeepsNothingWhenIfMatchIsMissingOrAStar(String ifMatch) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, ifMatch,
				"{\"description\": \"A change without a revision.\"}");

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void patchGivesRevisionMismatchAndKeepsTheFirstChangeWhenASecondPatchSendsTheRevisionOfTheSameRead()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				"{\"description\": \"The change of client 1.\"}")).as("the first change").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				"{\"description\": \"The change of client 2.\"}");

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
		assertThat(JsonPath.<String>read(afterTheFirst.body(), "$.description")).as("the kept description")
			.isEqualTo("The change of client 1.");
	}

	/** 2 header lines have the same meaning as a list in 1 line, and a list names no revision number. */
	@Test
	void patchGivesRevisionMismatchWhenTheRequestHasTheHeaderIfMatchTwoTimes() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = mvc.patch().uri(InvokerRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.IF_MATCH, read.etag(), "\"2\"")
			.contentType(InvokerRequests.MERGE_PATCH_JSON)
			.content("{\"name\": \"Desk\"}")
			.exchange();

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * A change of the full invoker comes after the read. Core examines the revision number before the body, so the body
	 * error does not show.
	 */
	@Test
	void patchGivesRevisionMismatchWhenTheRevisionIsOldAndTheBodyHasAnotherField() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "The first change."))).as("the first change").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(), "{\"operations\": []}");

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
	}

	@Test
	void patchGivesInvokerNameInUseAndKeepsNothingWhenTheNameIsTheNameOfAnotherInvokerOfTheOwnerInOtherCase()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		InvokerChanges.uploadExample(mvc, owner);
		String trackerKey = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, trackerKey);

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), trackerKey, read.etag(),
				"{\"name\": \"EXAMPLE DESK\"}");

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, "invoker-name-in-use");
		InvokerChanges.assertUnchanged(mvc, owner, trackerKey, read);
	}

	/** XML 1.0 has no place for U+0001, so the description breaks the check of the invoker that results. */
	@Test
	void patchGivesInvalidInvokerWithTheJsonPathAndKeepsNothingWhenTheDescriptionHasACharacterThatXmlCannotHold()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String body = InvokerChanges.jsonOf("{}").put("description", "The tickets\u0001 of the help desk.").toString();

		MvcTestResult change = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(), body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(change), "$.errors");
		assertThat(errors).as("the errors").contains(error("$.description", CheckErrorCode.INVALID_VALUE));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * The test compares the change of the invoker of another owner with a change of the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte. Core examines the access before the header
	 * {@code If-Match}, so a change without the header gets 404 too, and not 428.
	 */
	@ParameterizedTest(name = "with If-Match: {0}")
	@ValueSource(booleans = { true, false })
	void patchGivesTheResponseOfAnUnknownKeyAndChangesNothingWhenAnotherUserPatchesTheInvoker(boolean withIfMatch)
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String ifMatch = withIfMatch ? read.etag() : null;
		String body = "{\"description\": \"A change of another OpenCelium user.\"}";

		MvcTestResult changeOfAnother = InvokerRequests.patch(mvc, other.sessionJwt(), key, ifMatch, body);

		LoginRequests.assertProblem(changeOfAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
		removeDirectly(key);
		MvcTestResult changeOfUnknown = InvokerRequests.patch(mvc, other.sessionJwt(), key, ifMatch, body);
		LoginRequests.assertProblem(changeOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(changeOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(changeOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
	}

	/** The marker stands in the hint, in a change that the check refuses and in a kept change. */
	@Test
	void patchLogsNoValueOfTheBodyWhenTheChangeIsRefusedAndWhenItIsKept(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String marker = InvokerFiles.marker();

		MvcTestResult refused = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.jsonOf("{}").put("hint", marker + "\u0001").toString());
		MvcTestResult kept = InvokerRequests.patch(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.jsonOf("{}").put("hint", marker).toString());

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(LoginRequests.bodyOf(refused)).as("the error response").doesNotContain(marker);
		assertThat(kept).as("the kept change").hasStatusOk();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** Removes the invoker in the database, without the endpoints, so that its key becomes an unknown key. */
	private void removeDirectly(String key) {
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
	}

	/** Changes the first header name of the first operation in the database, without the check of the endpoints. */
	private void storeHeaderName(String key, String name) {
		String place = "invoker.operations.0.request.headers.0.name";
		long changed = mongo.getCollection(COLLECTION)
			.updateOne(new Document("_id", key).append(place, new Document("$exists", true)),
					new Document("$set", new Document(place, name)))
			.getModifiedCount();
		assertThat(changed).as("the changed invoker").isEqualTo(1L);
	}

	/** An error item of the error response {@code invalid-invoker}. */
	private static Map<String, Object> error(String path, CheckErrorCode code) {
		return Map.of("path", path, "code", code.code(), "message", code.message());
	}

	/** A copy of the operation at the index of the array {@code operations} of the JSON form. */
	private static ObjectNode operation(String jsonForm, int index) {
		return (ObjectNode) InvokerChanges.jsonOf(jsonForm).get("operations").get(index).deepCopy();
	}

	/** @return the JSON form with the operation at the index of the array {@code operations} */
	private static String withOperation(String jsonForm, int index, ObjectNode operation) {
		ObjectNode changed = InvokerChanges.jsonOf(jsonForm);
		((ArrayNode) changed.get("operations")).set(index, operation);
		return changed.toString();
	}

}
