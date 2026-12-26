package io.opencelium.core.invoker.edit;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import tools.jackson.databind.JsonNode;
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

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner changes the full invoker with {@code PUT /api/invokers/{key}}: the body is the JSON form that the read gives,
 * with changes, and the header {@code If-Match} gives the revision number of the read. The response has the status code
 * 200, the JSON form of the changed invoker without the field {@code icon}, and the next revision number in the header
 * {@code ETag}; the next read gives the same, with the field {@code icon}, which is {@code null} for an invoker without
 * an icon. Each change adds 1 to the revision number. Core does not use the fields {@code key}, {@code owner} and
 * {@code icon}, and the sample body of each request and response.
 * <p>
 * A change whose revision number is not the stored one gets 412 and {@code revision-mismatch}, also a weak entity tag
 * and a change after an upload with replace. A change without {@code If-Match}, or with {@code *}, gets 428 and
 * {@code revision-required}. The revision number comes before the body, so an old revision number with a body error
 * gets 412. Of changes with the same revision number at the same time, core keeps 1.
 * <p>
 * A change that breaks the check gets 400 and {@code invalid-invoker}, with each error in the field {@code errors}: its
 * JSONPath, its code and its message, and no line number; a text with a character that XML 1.0 cannot hold breaks the
 * check too. A body that is not a JSON object gets 400 and
 * {@code invalid-change-body}. A body whose media type is not {@code application/json} gets 415 and
 * {@code unsupported-media-type}; a parameter of the media type, for example the character set, is permitted. No log
 * line shows a value of the body. A new invoker name that another invoker of the owner has, not case-sensitive, gets 409 and {@code invoker-name-in-use}; a change of only the case of the same name,
 * and the name of an invoker of another owner, are permitted. Each refused change keeps nothing.
 * <p>
 * The change of an invoker by an OpenCelium user without an access level on it gets the same response as an invoker key
 * that no invoker has, 404 and {@code invoker-not-found}, before core examines {@code If-Match}, and core changes
 * nothing.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerChangeIntegrationTest {

	private static final String COLLECTION = "invokers";

	/** The changes of the test that sends the same revision number at the same time. */
	private static final int PARALLEL_CHANGES = 8;

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerChangeIntegrationTest.class, () -> dataDir);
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
	void changeGivesTheChangedJsonFormAndTheNextEtagWhenTheOwnerChangesTheDescriptionOfARead() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(read.etag()).as("the header ETag of the read").isEqualTo("\"1\"");
		String changed = InvokerChanges.withDescription(read.body(), "The tickets of the help desk.");

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), changed);

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly("\"2\"");
		JSONAssert.assertEquals(InvokerChanges.withoutIcon(changed), LoginRequests.bodyOf(change),
				JSONCompareMode.STRICT);
		InvokerChanges.Read after = InvokerChanges.read(mvc, owner, key);
		assertThat(after.etag()).as("the header ETag of the next read").isEqualTo("\"2\"");
		JSONAssert.assertEquals(InvokerChanges.withIcon(LoginRequests.bodyOf(change), null), after.body(),
				JSONCompareMode.STRICT);
	}

	/** Only a change of the full invoker adds and removes an operation, so the body gives the new list. */
	@Test
	void changeKeepsTheNewOperationsWhenTheOwnerRemovesAnOperationAndAddsAnotherOne() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode jsonForm = InvokerChanges.jsonOf(read.body());
		ArrayNode operations = (ArrayNode) jsonForm.get("operations");
		ObjectNode added = (ObjectNode) operations.get(0).deepCopy();
		added.put("id", "listTickets").put("name", "List tickets");
		ObjectNode request = (ObjectNode) added.get("request");
		request.put("url", "{url}/tickets");
		request.remove("params");
		operations.remove(1);
		operations.add(added);
		object(jsonForm, "/operations/0/request/headers/0").put("value", "Key {apiKey}");
		String changed = jsonForm.toString();

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), changed);

		assertThat(change).as("the change").hasStatusOk();
		JSONAssert.assertEquals(InvokerChanges.withoutIcon(changed), LoginRequests.bodyOf(change),
				JSONCompareMode.STRICT);
		InvokerChanges.Read after = InvokerChanges.read(mvc, owner, key);
		assertThat(JsonPath.<List<String>>read(after.body(), "$.operations[*].id")).as("the operation IDs")
			.containsExactly("getTicket", "listTickets");
		JSONAssert.assertEquals(changed, after.body(), JSONCompareMode.STRICT);
	}

	/**
	 * The body names the invoker key of another invoker of the owner, another OpenCelium user as the owner, an icon,
	 * and other sample bodies. The changed invoker keeps its key, its owner and the samples of its fields, and the other
	 * invoker does not change.
	 */
	@Test
	void changeIgnoresTheKeyTheOwnerTheIconAndTheSampleBodiesWhenTheBodyHasThem() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		String trackerKey = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		InvokerChanges.Read tracker = InvokerChanges.read(mvc, owner, trackerKey);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String expected = InvokerChanges.withDescription(read.body(), "The tickets of the help desk.");
		ObjectNode jsonForm = InvokerChanges.jsonOf(expected);
		jsonForm.put("key", trackerKey).put("owner", other.userId()).put("icon", "/api/invokers/icon.png");
		object(jsonForm, "/operations/1/request").putObject("body").put("unknown", "sample");
		object(jsonForm, "/operations/0/responses/0").putArray("body").add(1).add(2);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), jsonForm.toString());

		assertThat(change).as("the change").hasStatusOk();
		JSONAssert.assertEquals(InvokerChanges.withoutIcon(expected), LoginRequests.bodyOf(change),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals(InvokerChanges.withIcon(expected, null), InvokerChanges.read(mvc, owner, key).body(),
				JSONCompareMode.STRICT);
		InvokerChanges.assertUnchanged(mvc, owner, trackerKey, tracker);
		assertThat(InvokerRequests.read(mvc, other.sessionJwt(), key)).as("the read by the other OpenCelium user")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(storedOwnerOf(key)).as("the stored owner").isEqualTo(owner.userId());
	}

	@Test
	void changeGivesOneMoreRevisionWhenEachChangeOfTheOwnerSendsTheLastEtag() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);

		for (int revision = 1; revision <= 3; revision++) {
			InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
			assertThat(read.etag()).as("the header ETag before the change %d", revision)
				.isEqualTo("\"" + revision + "\"");

			MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
					InvokerChanges.withDescription(read.body(), "Change " + revision));

			assertThat(change).as("the change %d", revision).hasStatusOk();
			assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change %d",
					revision).containsExactly("\"" + (revision + 1) + "\"");
		}
		assertThat(InvokerChanges.read(mvc, owner, key).etag()).as("the header ETag after 3 changes").isEqualTo("\"4\"");
	}

	@Test
	void changeGivesRevisionMismatchAndKeepsNothingWhenASecondClientSendsTheRevisionOfAReadBeforeTheFirstChange()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read readOfClient1 = InvokerChanges.read(mvc, owner, key);
		InvokerChanges.Read readOfClient2 = InvokerChanges.read(mvc, owner, key);
		MvcTestResult first = InvokerRequests.change(mvc, owner.sessionJwt(), key, readOfClient1.etag(),
				InvokerChanges.withDescription(readOfClient1.body(), "The change of client 1."));
		assertThat(first).as("the change of client 1").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);

		MvcTestResult second = InvokerRequests.change(mvc, owner.sessionJwt(), key, readOfClient2.etag(),
				InvokerChanges.withDescription(readOfClient2.body(), "The change of client 2."));

		LoginRequests.assertProblem(second, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
		assertThat(JsonPath.<String>read(afterTheFirst.body(), "$.description")).as("the kept description")
			.isEqualTo("The change of client 1.");
	}

	/**
	 * The stored revision number is 1. A revision number that is not stored, a weak entity tag, and an entity tag that
	 * is not the written form of the revision number do not match it in a strong comparison.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"2\"", "W/\"1\"", "\"01\"", "\"abc\"" })
	void changeGivesRevisionMismatchAndKeepsNothingWhenIfMatchIsNotTheStoredRevision(String ifMatch)
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, ifMatch,
				InvokerChanges.withDescription(read.body(), "A change with another revision."));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@ParameterizedTest(name = "{0}")
	@NullSource
	@ValueSource(strings = "*")
	void changeGivesRevisionRequiredAndKeepsNothingWhenIfMatchIsMissingOrAStar(String ifMatch) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, ifMatch,
				InvokerChanges.withDescription(read.body(), "A change without a revision."));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, "revision-required");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** Core examines the revision number before the body, so the body error does not show. */
	@Test
	void changeGivesRevisionMismatchWhenTheRevisionIsOldAndTheBodyBreaksTheCheck() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "The first change."))).as("the first change").hasStatusOk();
		InvokerChanges.Read afterTheFirst = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				withDuplicateOperationId(read.body()));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheFirst);
	}

	/** The replace of the upload adds 1 to the revision number, so a change with the revision of the read gets 412. */
	@Test
	void changeGivesRevisionMismatchAndKeepsTheUploadWhenAnUploadWithReplaceReplacedTheInvokerAfterTheRead()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		List<String> replaced = InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("desk.xml", InvokerFiles.example())));
		assertThat(replaced).as("the invoker key of the replace").containsExactly(key);
		InvokerChanges.Read afterTheReplace = InvokerChanges.read(mvc, owner, key);
		assertThat(afterTheReplace.etag()).as("the header ETag after the replace").isEqualTo("\"2\"");

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "A change after the replace."));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		InvokerChanges.assertUnchanged(mvc, owner, key, afterTheReplace);
	}

	/**
	 * The changes start together, each with its own description and the revision number 1. Exactly 1 of them is kept,
	 * and each other one gets 412. Each change comes from another OpenCelium user, because core handles 1 invoker request
	 * of a user at a time.
	 */
	@Test
	void changeKeepsExactlyOneChangeWhenChangesWithTheSameRevisionArriveAtTheSameTime() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		mongo.getCollection("invokers")
			.updateOne(new Document("_id", key),
					new Document("$set", new Document("acl", List.of(everyoneEntry("edit")))));
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<MvcTestResult>> changes = new ArrayList<>();

		try (ExecutorService clients = Executors.newFixedThreadPool(PARALLEL_CHANGES)) {
			for (int client = 1; client <= PARALLEL_CHANGES; client++) {
				String body = InvokerChanges.withDescription(read.body(), "The change of client " + client + ".");
				LoggedInUser editor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
				changes.add(clients.submit(() -> {
					assertThat(start.await(30, TimeUnit.SECONDS)).as("the start of the changes").isTrue();
					return InvokerRequests.change(mvc, editor.sessionJwt(), key, read.etag(), body);
				}));
			}
			start.countDown();
		}

		List<MvcTestResult> kept = new ArrayList<>();
		for (Future<MvcTestResult> future : changes) {
			MvcTestResult change = future.get(60, TimeUnit.SECONDS);
			if (change.getResponse().getStatus() == HttpStatus.OK.value()) {
				kept.add(change);
			}
			else {
				LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
			}
		}
		assertThat(kept).as("the kept changes").hasSize(1);
		InvokerChanges.Read after = InvokerChanges.read(mvc, owner, key);
		assertThat(after.etag()).as("the header ETag after the changes").isEqualTo("\"2\"");
		assertThat(JsonPath.<String>read(after.body(), "$.description")).as("the kept description")
			.isEqualTo(JsonPath.<String>read(LoginRequests.bodyOf(kept.get(0)), "$.description"));
	}

	/**
	 * 2 operations with the same ID and a method outside the list break the structure. The rules examine only a
	 * correct structure, the same as at the upload, so the 2 structure errors are the errors of the response. Each
	 * error has only its JSONPath, its code and its fixed message.
	 */
	@Test
	void changeGivesInvalidInvokerWithTheJsonPathOfEachErrorAndKeepsNothingWhenTheBodyBreaksTheCheck()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode jsonForm = InvokerChanges.jsonOf(withDuplicateOperationId(read.body()));
		object(jsonForm, "/operations/0/request").put("method", "FETCH");

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), jsonForm.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(change), "$.errors");
		assertThat(errors).as("the errors").contains(
				error("$.operations[1].id", CheckErrorCode.DUPLICATE_VALUE),
				error("$.operations[0].request.method", CheckErrorCode.INVALID_VALUE));
		assertThat(errors).as("the fields of each error")
			.allSatisfy(item -> assertThat(item).containsOnlyKeys("path", "code", "message"));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * XML 1.0 has no place for U+0001, so the same text in a file is no well-formed XML, and a download of the changed
	 * invoker would give a broken file.
	 */
	@Test
	void changeGivesInvalidInvokerWithInvalidValueAndKeepsNothingWhenTheDescriptionHasACharacterThatXmlCannotHold()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				InvokerChanges.withDescription(read.body(), "The tickets\u0001 of the help desk."));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(change), "$.errors");
		assertThat(errors).as("the errors").contains(error("$.description", CheckErrorCode.INVALID_VALUE));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/**
	 * The tags are an array of texts. An object with the key {@code tag} is no tag, so core keeps no tag of it and loses
	 * no text: the key is an unknown field at the place of the array.
	 */
	@Test
	void changeGivesInvalidInvokerWithUnknownElementAndKeepsNothingWhenTheTagsAreAnObjectWithTheKeyTag()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		ObjectNode jsonForm = InvokerChanges.jsonOf(read.body());
		jsonForm.putObject("tags").put("tag", "crm");

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), jsonForm.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-invoker");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(change), "$.errors");
		assertThat(errors).as("the errors").contains(error("$.tags.tag", CheckErrorCode.UNKNOWN_ELEMENT));
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[1, 2]", "\"Example Desk\"", "not JSON", "{\"name\": " })
	void changeGivesInvalidChangeBodyAndKeepsNothingWhenTheBodyIsNotAJsonObject(String body) throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-change-body");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** The body is a valid JSON form, so only the media type refuses the change. */
	@Test
	void changeGivesUnsupportedMediaTypeAndKeepsNothingWhenTheMediaTypeIsNotJson() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), MediaType.TEXT_PLAIN,
				InvokerChanges.withDescription(read.body(), "A change as a text."));

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	/** A parameter of the media type, for example the character set, keeps the media type JSON. */
	@Test
	void changeGivesTheChangedInvokerWhenTheMediaTypeIsJsonWithACharacterSet() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				MediaType.parseMediaType("application/json;charset=UTF-8"),
				InvokerChanges.withDescription(read.body(), "A change with a character set."));

		assertThat(change).as("the change").hasStatusOk();
	}

	/** The marker stands in the value of a header, the place of a credential, in a refused and in a kept change. */
	@Test
	void changeLogsNoValueOfTheBodyWhenTheBodyBreaksTheCheckAndWhenTheChangeIsKept(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String marker = InvokerFiles.marker();
		ObjectNode jsonForm = InvokerChanges.jsonOf(read.body());
		object(jsonForm, "/operations/0/request/headers/0").put("value", marker);
		String withMarker = jsonForm.toString();

		MvcTestResult refused = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				withDuplicateOperationId(withMarker));
		MvcTestResult kept = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(), withMarker);

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(LoginRequests.bodyOf(refused)).as("the error response").doesNotContain(marker);
		assertThat(kept).as("the kept change").hasStatusOk();
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void changeGivesInvokerNameInUseAndKeepsNothingWhenTheNewNameIsTheNameOfAnotherInvokerOfTheOwnerInOtherCase()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		InvokerChanges.uploadExample(mvc, owner);
		String trackerKey = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, trackerKey);

		for (String name : List.of("EXAMPLE DESK", "Example Desk")) {
			MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), trackerKey, read.etag(),
					withName(read.body(), name));

			LoginRequests.assertProblem(change, HttpStatus.CONFLICT, "invoker-name-in-use");
			InvokerChanges.assertUnchanged(mvc, owner, trackerKey, read);
		}
	}

	@Test
	void changeGivesTheChangedNameWhenTheChangeOnlyChangesTheCaseOfTheSameName() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				withName(read.body(), "EXAMPLE DESK"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(change), "$.name")).as("the name of the response")
			.isEqualTo("EXAMPLE DESK");
		assertThat(JsonPath.<String>read(InvokerChanges.read(mvc, owner, key).body(), "$.name")).as("the name of the next read")
			.isEqualTo("EXAMPLE DESK");
	}

	@Test
	void changeGivesTheChangedNameWhenOnlyAnInvokerOfAnotherOwnerHasTheName() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.upload(mvc, other, "token-desk.xml", InvokerFiles.authenticationExample());
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), key, read.etag(),
				withName(read.body(), "Example Token Desk"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(JsonPath.<String>read(InvokerChanges.read(mvc, owner, key).body(), "$.name")).as("the name of the next read")
			.isEqualTo("Example Token Desk");
	}

	/**
	 * The test compares the change of the invoker of another owner with a change of the same invoker key after the
	 * invoker is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void changeGivesTheResponseOfAnUnknownKeyAndChangesNothingWhenAnotherUserChangesTheInvoker()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		String changed = InvokerChanges.withDescription(read.body(), "A change of another OpenCelium user.");

		MvcTestResult changeOfAnother = InvokerRequests.change(mvc, other.sessionJwt(), key, read.etag(), changed);

		LoginRequests.assertProblem(changeOfAnother, HttpStatus.NOT_FOUND, "invoker-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
		removeDirectly(key);
		MvcTestResult changeOfUnknown = InvokerRequests.change(mvc, other.sessionJwt(), key, read.etag(), changed);
		LoginRequests.assertProblem(changeOfUnknown, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(changeOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(changeOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
	}

	/** Core examines the access before the header {@code If-Match}, so the change gets 404 and not 428. */
	@Test
	void changeGivesInvokerNotFoundAndChangesNothingWhenAnotherUserSendsNoIfMatch() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, other.sessionJwt(), key, null,
				InvokerChanges.withDescription(read.body(), "A change of another OpenCelium user."));

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "invoker-not-found");
		InvokerChanges.assertUnchanged(mvc, owner, key, read);
	}

	@Test
	void changeGivesInvokerNotFoundWhenNoInvokerHasTheKey() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), unknownKey(), read.etag(), read.body());

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	private String storedOwnerOf(String key) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored invoker").isNotNull();
		return stored.getString("owner");
	}

	/** Removes the invoker in the database, without the endpoints, so that its key becomes an unknown key. */
	private void removeDirectly(String key) {
		long removed = mongo.getCollection(COLLECTION).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed invoker").isEqualTo(1L);
	}

	/** An error item of the error response {@code invalid-invoker}. */
	private static Map<String, Object> error(String path, CheckErrorCode code) {
		return Map.of("path", path, "code", code.code(), "message", code.message());
	}

	private static String withName(String jsonForm, String name) {
		ObjectNode changed = InvokerChanges.jsonOf(jsonForm);
		changed.put("name", name);
		return changed.toString();
	}

	/** The JSON form of the example file with the ID of its first operation for the second operation too. */
	private static String withDuplicateOperationId(String jsonForm) {
		ObjectNode changed = InvokerChanges.jsonOf(jsonForm);
		object(changed, "/operations/1").put("id", "getTicket");
		return changed.toString();
	}

	private static ObjectNode object(JsonNode root, String pointer) {
		return (ObjectNode) root.at(pointer);
	}

	/** An invoker key of the form of core that no invoker has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
