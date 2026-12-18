package io.opencelium.core.invoker.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user makes an invoker with {@code POST /api/invokers} and the JSON form of the invoker as a body with the
 * media type {@code application/json}. The response has the status code 201, the JSON form of the new invoker with the
 * field {@code key}, the path of the new invoker in the header {@code Location}, and the revision number 1 in the header
 * {@code ETag}. The next read gives the same JSON form, with the field {@code icon}, which is {@code null}. The sender is
 * the owner, and the new invoker has no ACL entries. Core does not use the fields {@code key}, {@code owner} and
 * {@code icon}, and the sample body of each request and response, so the read of an invoker with a new name makes a
 * copy of it.
 * <p>
 * A name that another invoker of the sender has, not case-sensitive, gets 409 and {@code invoker-name-in-use}, and core
 * adds no number to it; the name of an invoker of another owner is permitted. A body that breaks the check gets 400 and
 * {@code invalid-invoker}, with the JSONPath, the code and the message of each error. A body that is not a JSON object
 * gets 400 and {@code invalid-change-body}. A body above the limit {@code invokers.max-size-mb} gets 413 and
 * {@code invoker-too-large}. A body with another media type than JSON or multipart goes to the upload, which gives 415
 * and {@code unsupported-media-type}. Each refused make keeps nothing, and no log line shows a value of the body.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class InvokerMakeIntegrationTest {

	private static final String COLLECTION = "invokers";

	private static final String MAX_SIZE = "invokers.max-size-mb";

	private static final int MB = 1_048_576;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, InvokerMakeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
	}

	@Test
	void makeGivesCreatedWithTheLocationTheFirstEtagAndTheJsonFormWithTheKeyWhenTheJsonFormIsValid()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), InvokerFiles.exampleJsonForm());

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED)
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String key = keyOf(make);
		assertThat(make.getResponse().getHeaders(HttpHeaders.LOCATION)).as("the header Location")
			.containsExactly(InvokerRequests.PATH + "/" + key);
		assertThat(make.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals(InvokerFiles.exampleJsonForm(), withoutKey(LoginRequests.bodyOf(make)),
				JSONCompareMode.STRICT);
		InvokerChanges.Read read = InvokerChanges.read(mvc, owner, key);
		assertThat(read.etag()).as("the header ETag of the read").isEqualTo("\"1\"");
		JSONAssert.assertEquals(InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null), read.body(),
				JSONCompareMode.STRICT);
	}

	/** The revision number of the make is the one that the first change of the new invoker sends. */
	@Test
	void makeGivesTheRevisionThatTheFirstChangeSendsInIfMatch() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), InvokerFiles.exampleJsonForm());
		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		String etag = make.getResponse().getHeader(HttpHeaders.ETAG);

		MvcTestResult change = InvokerRequests.change(mvc, owner.sessionJwt(), keyOf(make), etag,
				InvokerChanges.withDescription(withoutKey(LoginRequests.bodyOf(make)), "The first change."));

		assertThat(change).as("the change after the make").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly("\"2\"");
	}

	/**
	 * The body names the invoker key of another invoker of the sender, another OpenCelium user as the owner, an icon,
	 * and other sample bodies. The new invoker gets its own key, the sender as its owner, no ACL entries, no icon and
	 * the samples of its fields, and the other invoker does not change.
	 */
	@Test
	void makeIgnoresTheKeyTheOwnerTheIconAndTheSampleBodiesWhenTheBodyHasThem() throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String trackerKey = InvokerChanges.upload(mvc, owner, "tracker.xml", InvokerFiles.paginationExample());
		InvokerChanges.Read tracker = InvokerChanges.read(mvc, owner, trackerKey);
		ObjectNode jsonForm = InvokerChanges.jsonOf(InvokerFiles.exampleJsonForm());
		jsonForm.put("key", trackerKey).put("owner", other.userId()).put("icon", "/api/invokers/icon.png");
		object(jsonForm, "/operations/1/request").putObject("body").put("unknown", "sample");
		object(jsonForm, "/operations/0/responses/0").putArray("body").add(1).add(2);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), jsonForm.toString());

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		String key = keyOf(make);
		assertThat(key).as("the invoker key of the new invoker").isNotEqualTo(trackerKey);
		JSONAssert.assertEquals(InvokerFiles.exampleJsonForm(), withoutKey(LoginRequests.bodyOf(make)),
				JSONCompareMode.STRICT);
		JSONAssert.assertEquals(InvokerChanges.withIcon(InvokerFiles.exampleJsonForm(), null),
				InvokerChanges.read(mvc, owner, key).body(), JSONCompareMode.STRICT);
		InvokerChanges.assertUnchanged(mvc, owner, trackerKey, tracker);
		assertThat(storedOwnerOf(key)).as("the stored owner").isEqualTo(owner.userId());
		assertNoEntries(owner, key);
		assertThat(InvokerRequests.read(mvc, other.sessionJwt(), key)).as("the read by the other OpenCelium user")
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	/**
	 * The original invoker is shared with each OpenCelium user of the tenant. The copy gets a new invoker key and none
	 * of the ACL entries of the original, and the original does not change.
	 */
	@Test
	void makeGivesACopyWithANewKeyAndNoEntriesWhenTheBodyIsTheReadOfASharedInvokerWithANewName()
			throws JSONException {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String originalKey = InvokerChanges.uploadExample(mvc, owner);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), originalKey,
				InvokerRequests.shareWithEveryoneBody("view"))).as("the share of the original").hasStatusOk();
		InvokerChanges.Read original = InvokerChanges.read(mvc, owner, originalKey);
		String copy = withName(original.body(), "Example Desk Copy");

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), copy);

		assertThat(make).as("the make of the copy").hasStatus(HttpStatus.CREATED);
		String copyKey = keyOf(make);
		assertThat(copyKey).as("the invoker key of the copy").isNotEqualTo(originalKey);
		JSONAssert.assertEquals(InvokerChanges.withIcon(copy, null), InvokerChanges.read(mvc, owner, copyKey).body(),
				JSONCompareMode.STRICT);
		assertNoEntries(owner, copyKey);
		assertThat(InvokerRequests.read(mvc, other.sessionJwt(), copyKey)).as("the read of the copy by another user")
			.hasStatus(HttpStatus.NOT_FOUND);
		InvokerChanges.assertUnchanged(mvc, owner, originalKey, original);
	}

	@Test
	void makeGivesInvokerNameInUseAndKeepsNothingWhenTheSenderHasTheNameAlsoInOtherCase() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = InvokerChanges.uploadExample(mvc, owner);

		for (String name : List.of("Example Desk", "EXAMPLE DESK")) {
			MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(),
					withName(InvokerFiles.exampleJsonForm(), name));

			LoginRequests.assertProblem(make, HttpStatus.CONFLICT, "invoker-name-in-use");
		}
		assertThat(listedKeysOf(owner)).as("the invokers of the sender").containsExactly(key);
	}

	/** The invoker names are unique for each owner, so core keeps the name as it is and adds no number. */
	@Test
	void makeGivesCreatedWithTheSameNameWhenOnlyAnInvokerOfAnotherOwnerHasTheName() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		InvokerChanges.uploadExample(mvc, other);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), InvokerFiles.exampleJsonForm());

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(make), "$.name")).as("the name of the new invoker")
			.isEqualTo("Example Desk");
	}

	/**
	 * 2 operations with the same ID break the structure. Each error has only its JSONPath, its code and its fixed
	 * message, and no line number.
	 */
	@Test
	void makeGivesInvalidInvokerWithTheJsonPathOfEachErrorAndKeepsNothingWhenTheBodyBreaksTheCheck() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(),
				withDuplicateOperationId(InvokerFiles.exampleJsonForm()));

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-invoker");
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(make), "$.errors");
		assertThat(errors).as("the errors").contains(error("$.operations[1].id", CheckErrorCode.DUPLICATE_VALUE));
		assertThat(errors).as("the fields of each error")
			.allSatisfy(item -> assertThat(item).containsOnlyKeys("path", "code", "message"));
		assertThat(listedKeysOf(owner)).as("the invokers of the sender").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[1, 2]", "\"Example Desk\"", "not JSON", "{\"name\": " })
	void makeGivesInvalidChangeBodyAndKeepsNothingWhenTheBodyIsNotAJsonObject(String body) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-change-body");
		assertThat(listedKeysOf(owner)).as("the invokers of the sender").isEmpty();
	}

	/** The spaces after the JSON object are a part of the body, and they do not change the invoker. */
	@Test
	void makeGivesCreatedWhenTheBodyHasExactlyTheLimitOf1Mb() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		setLimit(1);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), MediaType.APPLICATION_JSON,
				padded(InvokerFiles.exampleJsonForm(), MB));

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
	}

	@Test
	void makeGivesInvokerTooLargeAndKeepsNothingWhenTheBodyIsOneByteAboveTheLimitOf1Mb() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		setLimit(1);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), MediaType.APPLICATION_JSON,
				padded(InvokerFiles.exampleJsonForm(), MB + 1));

		LoginRequests.assertProblem(make, HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large");
		assertThat(listedKeysOf(owner)).as("the invokers of the sender").isEmpty();
	}

	/** A parameter of the media type, for example the character set, keeps the media type JSON. */
	@Test
	void makeGivesCreatedWhenTheMediaTypeIsJsonWithACharacterSet() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(),
				MediaType.parseMediaType("application/json;charset=UTF-8"),
				InvokerFiles.exampleJsonForm().getBytes(StandardCharsets.UTF_8));

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
	}

	/**
	 * The make takes only the media type JSON, and the upload keeps each other media type. The body is a valid JSON
	 * form, so only the media type sends it to the upload, which refuses it: a make that takes more media types breaks
	 * this test.
	 */
	@Test
	void makeGivesUnsupportedMediaTypeAndKeepsNothingWhenTheMediaTypeIsNeitherJsonNorMultipart() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult make = InvokerRequests.make(mvc, owner.sessionJwt(), MediaType.TEXT_PLAIN,
				InvokerFiles.exampleJsonForm().getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(make, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(listedKeysOf(owner)).as("the invokers of the sender").isEmpty();
	}

	/** The marker stands in the value of a header, the place of a credential, in a refused and in a kept make. */
	@Test
	void makeLogsNoValueOfTheBodyWhenTheBodyBreaksTheCheckAndWhenTheMakeIsKept(CapturedOutput output) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String marker = InvokerFiles.marker();
		ObjectNode jsonForm = InvokerChanges.jsonOf(InvokerFiles.exampleJsonForm());
		object(jsonForm, "/operations/0/request/headers/0").put("value", marker);
		String withMarker = jsonForm.toString();

		MvcTestResult refused = InvokerRequests.make(mvc, owner.sessionJwt(), withDuplicateOperationId(withMarker));
		MvcTestResult kept = InvokerRequests.make(mvc, owner.sessionJwt(), withMarker);

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, "invalid-invoker");
		assertThat(LoginRequests.bodyOf(refused)).as("the error response").doesNotContain(marker);
		assertThat(kept).as("the kept make").hasStatus(HttpStatus.CREATED);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	private void setLimit(int megabytes) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(MAX_SIZE, String.valueOf(megabytes)));
		assertThat(change).as("the change of the limit to %d MB", megabytes).hasStatusOk();
	}

	/** The owner and the ACL entries of the invoker, as its owner reads them: the owner and no ACL entry. */
	private void assertNoEntries(LoggedInUser owner, String key) throws JSONException {
		MvcTestResult access = InvokerRequests.readAccess(mvc, owner.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		JSONAssert.assertEquals("the owner and the ACL entries",
				"{ \"owner\": \"" + usernameOf(owner) + "\", \"entries\": [] }", LoginRequests.bodyOf(access),
				JSONCompareMode.STRICT);
	}

	/**
	 * The invoker keys of the invokers that the OpenCelium user owns, from its list. Another test of the class can share
	 * an invoker with each OpenCelium user of the tenant, so the list can also hold invokers of other owners.
	 */
	private List<String> listedKeysOf(LoggedInUser user) {
		String username = usernameOf(user);
		return InvokerRequests.listedAccessOf(InvokerRequests.list(mvc, user.sessionJwt()))
			.entrySet()
			.stream()
			.filter(item -> username.equals(item.getValue().owner()))
			.map(Map.Entry::getKey)
			.toList();
	}

	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	private String storedOwnerOf(String key) {
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored invoker").isNotNull();
		return stored.getString("owner");
	}

	/** The invoker key in the body of a make that core kept. */
	private static String keyOf(MvcTestResult make) {
		String key = JsonPath.read(LoginRequests.bodyOf(make), "$.key");
		assertThat(key).as("the invoker key of the make").isNotBlank();
		return key;
	}

	/** @return the body of a make without the field {@code key}: the JSON form of the new invoker */
	private static String withoutKey(String body) {
		ObjectNode form = InvokerChanges.jsonOf(body);
		form.remove("key");
		return form.toString();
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

	/**
	 * @param jsonForm a JSON form
	 * @param bytes    the size of the body, at least the size of the JSON form in UTF-8
	 * @return the JSON form in UTF-8 with spaces after it, so that the body has exactly the number of bytes
	 */
	private static byte[] padded(String jsonForm, int bytes) {
		byte[] form = jsonForm.getBytes(StandardCharsets.UTF_8);
		assertThat(form.length).as("the size of the JSON form").isLessThanOrEqualTo(bytes);
		byte[] body = Arrays.copyOf(form, bytes);
		Arrays.fill(body, form.length, bytes, (byte) ' ');
		return body;
	}

}
