package io.opencelium.core.connector.edit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner or the tenant admin changes the name, the description or the time limit of a connector with
 * {@code PATCH /api/connectors/{key}} and the header {@code If-Match} with the revision number of a read. Only the
 * fields of the body change: the response has the status code 200, the read form of the changed connector, and the
 * next revision number in the header {@code ETag}, and a read after the change gives the same. {@code null} removes the
 * description, and gives the time limit the default of 30 seconds.
 * <p>
 * Core refuses a change and keeps nothing, so that a read after it gives the fields and the revision number of the read
 * before it:
 * <ul>
 * <li>A field of the body outside the change, for example {@code invoker}, {@code values} or
 * {@code tlsCertificateCheck}, or a field that breaks a rule of the body table, gets 400 and {@code invalid-connector},
 * whose field {@code errors} names the field.</li>
 * <li>The name of another connector of the same owner, not case-sensitive, gets 409 and {@code connector-name-in-use}.
 * Only the connectors of the owner count, also when the tenant admin sends the change, and a change of only the case of
 * the name of the same connector is permitted.</li>
 * <li>Without {@code If-Match}, or with {@code *}, the change gets 428 and {@code revision-required}; with a revision
 * number other than the stored one, or a weak entity tag, 412 and {@code revision-mismatch}.</li>
 * <li>An OpenCelium user without an access level on the connector gets the response of a connector key that no
 * connector has, 404 and {@code connector-not-found}.</li>
 * </ul>
 * The status codes come in this order: 404 of the connector, then 428 and 412, then 400. The default admin of the setup
 * has the role {@code ADMIN} and is the tenant admin; the other OpenCelium users of the tests have the role
 * {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorFieldsChangeTest {

	private static final String CONNECTORS = "connectors";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NOT_FOUND_CODE = "connector-not-found";

	private static final String INVALID_CODE = "invalid-connector";

	private static final String NAME_IN_USE_CODE = "connector-name-in-use";

	private static final String REVISION_REQUIRED_CODE = "revision-required";

	private static final String REVISION_MISMATCH_CODE = "revision-mismatch";

	/** A body that breaks a rule of the change only by a field outside it. */
	private static final String OUTSIDE_FIELD_BODY = "{\"name\": \"Desk Test\", \"invoker\": \"invoker-2\"}";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorFieldsChangeTest.class, () -> dataDir);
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
	 * The connector has a description, a time limit of 45 seconds and the values of 3 items. The change of the name
	 * leaves each other field, and the stored values with the secret of the protected item, as they are.
	 */
	@Test
	void changeFieldsGivesTheReadFormWithTheNewNameAndTheNextEtagAndKeepsEachOtherFieldWhenTheOwnerChangesTheName()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		ObjectNode make = ConnectorRequests.body("Desk Prod", owner.invokerKey(),
				Map.of("url", "https://desk.example.org", "apiKey", apiKey, "team", "blue"));
		make.put("description", "The desk of the production.");
		make.put("timeoutSeconds", 45);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), make.toString()));
		Read before = read(owner.sessionJwt(), key);
		assertThat(before.etag()).as("the header ETag of the read before the change").isEqualTo(FIRST_ETAG);
		Object storedValuesBefore = storedConnector(key).get("values");
		String expected = withField(before.body(), "name", "Desk Test");

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{\"name\": \"Desk Test\"}");

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(apiKey);
		Read after = read(owner.sessionJwt(), key);
		assertThat(after.etag()).as("the header ETag of the read after the change").isEqualTo(SECOND_ETAG);
		JSONAssert.assertEquals(expected, after.body(), JSONCompareMode.STRICT);
		assertThat(storedConnector(key).get("values")).as("the stored values after the change")
			.isEqualTo(storedValuesBefore);
	}

	@Test
	void changeFieldsGivesTheNewNameAndNullInOwnerWhenTheOwnerDoesNotExistAnyMore() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		String expected = withField(withField(read(owner.sessionJwt(), key).body(), "name", "Desk Test"), "owner",
				null);
		StoredConnectors.setMissingOwner(mongo, key);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, admin, key, FIRST_ETAG,
				nameBody("Desk Test"));

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected, read(admin, key).body(), JSONCompareMode.STRICT);
	}

	@Test
	void changeFieldsGivesTheNewDescriptionAndTimeLimitAndKeepsTheNameWhenTheBodyHasThemWithTheMediaTypeJson()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		String expected = withField(withField(before.body(), "description", "The desk of the tests."),
				"timeoutSeconds", 120);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				MediaType.APPLICATION_JSON,
				bytes("{\"description\": \"The desk of the tests.\", \"timeoutSeconds\": 120}"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected, read(owner.sessionJwt(), key).body(), JSONCompareMode.STRICT);
	}

	@Test
	void changeFieldsRemovesTheDescriptionAndGivesTheTimeLimitOf30SecondsWhenTheBodyGivesNullForThem()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode make = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue()));
		make.put("description", "The desk of the production.");
		make.put("timeoutSeconds", 45);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), make.toString()));
		Read before = read(owner.sessionJwt(), key);
		ObjectNode expected = (ObjectNode) JSON.readTree(before.body());
		expected.putNull("description");
		expected.put("timeoutSeconds", 30);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{\"description\": null, \"timeoutSeconds\": null}");

		assertThat(change).as("the change").hasStatusOk();
		JSONAssert.assertEquals(expected.toString(), LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		Read after = read(owner.sessionJwt(), key);
		assertThat(after.etag()).as("the header ETag of the read after the change").isEqualTo(SECOND_ETAG);
		JSONAssert.assertEquals(expected.toString(), after.body(), JSONCompareMode.STRICT);
	}

	/** Each body also has a valid new name, which core does not keep either. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsOutsideTheChange")
	void changeFieldsGivesInvalidConnectorNamingTheFieldAndKeepsNothingWhenTheBodyHasAFieldOutsideTheChange(
			String field, String body) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);

		assertInvalid(change, field, "unknown-field");
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	static Stream<Arguments> fieldsOutsideTheChange() {
		return Stream.of(arguments("invoker", "{\"name\": \"Desk Test\", \"invoker\": \"invoker-2\"}"),
				arguments("values", "{\"name\": \"Desk Test\", \"values\": {\"team\": \"red\"}}"),
				arguments("tlsCertificateCheck", "{\"name\": \"Desk Test\", \"tlsCertificateCheck\": false}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("ruleBreaks")
	void changeFieldsGivesInvalidConnectorNamingTheFieldAndKeepsNothingWhenAFieldBreaksARule(String form,
			String field, Object value, String problem) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		ObjectNode body = JSON.createObjectNode();
		body.set(field, JSON.valueToTree(value));

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				body.toString());

		assertInvalid(change, field, problem);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	static Stream<Arguments> ruleBreaks() {
		return Stream.of(arguments("a name of 101 characters", "name", "n".repeat(101), "outside-limits"),
				arguments("a name with a control character", "name", "Desk\nProd", "control-character"),
				arguments("a description of 1,001 characters", "description", "d".repeat(1_001), "outside-limits"),
				arguments("a time limit of 301 seconds", "timeoutSeconds", 301, "outside-limits"),
				arguments("a time limit that is a text", "timeoutSeconds", "30", "wrong-type"));
	}

	@Test
	void changeFieldsGivesConnectorNameInUseAndKeepsNothingWhenAnotherConnectorOfTheOwnerHasTheNameInAnyCase()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		make(owner, "Billing");
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		for (String name : List.of("Billing", "billing", "BILLING")) {
			MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
					nameBody(name));

			LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NAME_IN_USE_CODE);
		}
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@Test
	void changeFieldsGivesTheNameInTheNewCaseWhenTheChangeChangesOnlyTheCaseOfTheNameOfTheSameConnector() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Billing");

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				nameBody("BILLING"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertThat(change).bodyJson().extractingPath("$.name").isEqualTo("BILLING");
		assertThat(read(owner.sessionJwt(), key).body()).as("the read after the change").contains("\"BILLING\"");
	}

	@Test
	void changeFieldsGivesTheNewNameWhenOnlyAConnectorOfAnotherOwnerHasTheName() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner other = anOwnerWithTheConnectorInvoker();
		make(other, "Billing");
		String key = make(owner, "Desk Prod");

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				nameBody("billing"));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.name").isEqualTo("billing");
		assertThat(change).bodyJson().extractingPath("$.owner").isEqualTo(owner.username());
	}

	/**
	 * The tenant admin makes its own connector with the invoker of the owner, on which it has Admin. The connector
	 * names of the tenant admin do not count for a connector of another owner.
	 */
	@Test
	void changeFieldsGivesTheNewNameWhenTheTenantAdminGivesAConnectorOfAnotherOwnerTheNameOfAConnectorOfTheAdmin() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String adminName = "Admin Desk " + UUID.randomUUID();
		ConnectorRequests.keyOf(ConnectorRequests.make(mvc, admin,
				ConnectorRequests.body(adminName, owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
		String key = make(owner, "Desk Prod");

		MvcTestResult change = ConnectorRequests.changeFields(mvc, admin, key, FIRST_ETAG, nameBody(adminName));

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.name").isEqualTo(adminName);
		assertThat(change).bodyJson().extractingPath("$.owner").isEqualTo(owner.username());
	}

	@Test
	void changeFieldsGivesConnectorNameInUseWhenTheTenantAdminGivesAConnectorTheNameOfAnotherConnectorOfItsOwner()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		make(owner, "Billing");
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, admin, key, FIRST_ETAG, nameBody("billing"));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NAME_IN_USE_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The second change has the revision number of the read before the first change. */
	@Test
	void changeFieldsGivesRevisionMismatchAndKeepsTheFirstChangeWhenTheIfMatchIsTheRevisionBeforeAnotherChange()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		assertThat(ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG, nameBody("Desk Test")))
			.as("the first change")
			.hasStatusOk();
		Read afterFirst = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				nameBody("Desk Lab"));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		assertThat(afterFirst.etag()).as("the header ETag after the first change").isEqualTo(SECOND_ETAG);
		assertThat(afterFirst.body()).as("the read after the first change").contains("\"Desk Test\"");
		assertUnchanged(owner.sessionJwt(), key, afterFirst);
	}

	/** Core compares strongly: a weak entity tag of the stored revision number is no match. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "W/\"1\"", "\"2\"" })
	void changeFieldsGivesRevisionMismatchAndKeepsNothingWhenTheIfMatchIsNotTheStrongEtagOfTheStoredRevision(
			String ifMatch) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, ifMatch,
				nameBody("Desk Test"));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = "*")
	void changeFieldsGivesRevisionRequiredAndKeepsNothingWhenTheRequestHasNoIfMatchOrAStar(String ifMatch)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, ifMatch,
				nameBody("Desk Test"));

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@Test
	void changeFieldsGivesRevisionRequiredWhenTheRequestHasNoIfMatchAndTheBodyHasAFieldOutsideTheChange()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, null, OUTSIDE_FIELD_BODY);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** 2 header lines have the same meaning as a list in 1 line, and a list names no revision number. */
	@Test
	void changeFieldsGivesRevisionMismatchWhenTheRequestHasTheHeaderIfMatchTwoTimes() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = mvc.patch().uri(ConnectorRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.IF_MATCH, FIRST_ETAG, SECOND_ETAG)
			.contentType(ConnectorRequests.MERGE_PATCH_JSON)
			.content(nameBody("Desk Test"))
			.exchange();

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		JSONAssert.assertEquals(before.body(), read(owner.sessionJwt(), key).body(), JSONCompareMode.STRICT);
	}

	@Test
	void changeFieldsGivesRevisionMismatchWhenTheIfMatchIsAnOldRevisionAndTheBodyHasAFieldOutsideTheChange()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		assertThat(ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG, nameBody("Desk Test")))
			.as("the first change")
			.hasStatusOk();
		Read afterFirst = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				OUTSIDE_FIELD_BODY);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		assertUnchanged(owner.sessionJwt(), key, afterFirst);
	}

	/** The 404 of an unknown connector key comes before the header and before the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsToAnUnknownKey")
	void changeFieldsGivesConnectorNotFoundWhenNoConnectorHasTheKey(String form, String ifMatch, String body) {
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, sender.sessionJwt(), unknownKey(), ifMatch, body);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
	}

	static Stream<Arguments> requestsToAnUnknownKey() {
		return Stream.of(arguments("a valid change", FIRST_ETAG, nameBody("Desk Test")),
				arguments("no If-Match", null, nameBody("Desk Test")),
				arguments("no If-Match and a field outside the change", null, OUTSIDE_FIELD_BODY),
				arguments("a field outside the change", FIRST_ETAG, OUTSIDE_FIELD_BODY));
	}

	/**
	 * The test compares the response with the response for the same connector key after the connector is gone, so
	 * that the 2 responses can be equal in each byte. The 404 comes before the header, so a request without
	 * {@code If-Match} gets it too.
	 */
	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = FIRST_ETAG)
	void changeFieldsGivesTheResponseOfAnUnknownKeyAndKeepsNothingWhenAnotherOpenCeliumUserChangesTheConnector(
			String ifMatch) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult changeOfAnother = ConnectorRequests.changeFields(mvc, other.sessionJwt(), key, ifMatch,
				nameBody("Desk Test"));

		LoginRequests.assertProblem(changeOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
		long removed = mongo.getCollection(CONNECTORS).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed connector").isEqualTo(1L);
		MvcTestResult changeOfUnknown = ConnectorRequests.changeFields(mvc, other.sessionJwt(), key, ifMatch,
				nameBody("Desk Test"));
		LoginRequests.assertProblem(changeOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(changeOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(changeOfUnknown.getResponse().getContentType());
		assertThat(changeOfAnother.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
	}

	/** An access level on the invoker gives no access level on a connector of that invoker. */
	@Test
	void changeFieldsGivesConnectorNotFoundAndKeepsNothingWhenTheSenderHasAnAccessLevelOnTheInvokerButNotOnTheConnector()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner sender = anOwnerWithTheConnectorInvoker();
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), owner.invokerKey(),
				InvokerRequests.shareBody(sender.username(), "edit")))
			.as("the share of the invoker at edit")
			.hasStatusOk();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, sender.sessionJwt(), key, FIRST_ETAG,
				nameBody("Desk Test"));

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@Test
	void changeFieldsGivesTheReadFormAndTheNextEtagWhenTheTenantAdminChangesAConnectorOfAnotherOwner()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		String expected = withField(withField(before.body(), "name", "Desk Test"), "timeoutSeconds", 60);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, admin, key, FIRST_ETAG,
				"{\"name\": \"Desk Test\", \"timeoutSeconds\": 60}");

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		Read after = read(owner.sessionJwt(), key);
		assertThat(after.etag()).as("the header ETag of the read of the owner").isEqualTo(SECOND_ETAG);
		JSONAssert.assertEquals(expected, after.body(), JSONCompareMode.STRICT);
	}

	/** The response is {@code invalid-connector} with exactly 1 error, for the field with the problem code. */
	private static void assertInvalid(MvcTestResult change, String field, String problem) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CODE);
		List<Object> errors = JsonPath.read(LoginRequests.bodyOf(change), "$.errors[*]");
		assertThat(errors).as("the errors").hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].field").as("the field of the error").isEqualTo(field);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").as("the problem code").isEqualTo(problem);
	}

	/** The read gives the same read form and the same header {@code ETag} as the read before the refused change. */
	private void assertUnchanged(String sessionJwt, String key, Read before) throws JSONException {
		Read now = read(sessionJwt, key);
		assertThat(now.etag()).as("the header ETag of the read after the refused change").isEqualTo(before.etag());
		JSONAssert.assertEquals(before.body(), now.body(), JSONCompareMode.STRICT);
	}

	/** The read of the connector, which must succeed with 1 header {@code ETag}. */
	private Read read(String sessionJwt, String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, sessionJwt, key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(LoginRequests.bodyOf(read), etags.get(0));
	}

	/** The connector document, as the test MongoDB client reads it: the connector key is the document ID. */
	private Document storedConnector(String key) {
		Document stored = mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored connector %s", key).isNotNull();
		return stored;
	}

	/**
	 * A new OpenCelium user, logged in, with the username that core gives in the field {@code owner}, and the invoker
	 * key of its upload of {@link InvokerFiles#connectorExample()}.
	 */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return new Owner(user, stored.username(), invokerKey);
	}

	/** Makes a connector of the owner with its invoker and a value of the required protected item, and gives its key. */
	private String make(Owner owner, String name) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
	}

	/** @return the JSON object with the field set to the value; each other field stays as it is */
	private static String withField(String json, String field, Object value) {
		ObjectNode changed = (ObjectNode) JSON.readTree(json);
		changed.set(field, JSON.valueToTree(value));
		return changed.toString();
	}

	/** A body of a change of the name only; the name must need no JSON escape. */
	private static String nameBody(String name) {
		return "{\"name\": \"" + name + "\"}";
	}

	private static byte[] bytes(String body) {
		return body.getBytes(StandardCharsets.UTF_8);
	}

	/** A connector key of the form of core that no connector has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	/**
	 * A read of a connector.
	 *
	 * @param body the read form
	 * @param etag the value of the header {@code ETag}, for example {@code "1"} with the quotes
	 */
	private record Read(String body, String etag) {

	}

	/**
	 * An OpenCelium user who makes connectors.
	 *
	 * @param user       the stored and logged-in user
	 * @param username   its username
	 * @param invokerKey the invoker key of its invoker of the connector tests
	 */
	private record Owner(LoggedInUser user, String username, String invokerKey) {

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

}
