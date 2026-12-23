package io.opencelium.core.variables.store;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user reads 1 global variable with {@code GET /api/global-variables/{key}}. The owner and the tenant
 * admin get the status code 200 with the key, the name, the value, the description or {@code null}, {@code secret} as
 * {@code false} and {@code addresses} as {@code null} for a global variable that is not secret, the username of the
 * owner in {@code owner}, and the access level of the reader in {@code access}. The header {@code ETag} gives the
 * revision number as a strong entity tag. The value is the JSON value of the make, with each key and each digit of a
 * number. A session JWT is sufficient, also without a role.
 * <p>
 * Each other OpenCelium user gets the status code 404, the same response as for a key that no global variable has. A
 * global variable of another tenant also gets 404, also for its owner and for the tenant admin. The default admin of
 * the setup is the tenant admin; the other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableReadTest {

	private static final String NOT_FOUND = "global-variable-not-found";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableReadTest.class, () -> dataDir);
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
	TokenSignature signature;

	@Test
	void readGivesEachFieldOfTheMakeTheKeyTheOwnerTheAccessLevelAndTheEtagWhenTheOwnerReads() throws JSONException {
		LoggedInUser owner = logInAMember();
		String name = GlobalVariableRequests.aName();
		String key = make(owner, name, "\"Support\"", "The team of a new ticket.");

		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals(readForm(key, name, "The team of a new ticket.", owner), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	/** The names of the keys are names with a meaning for the database or for its client. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"Support\"", "\"\"", "\"a\\u0000b\"", "42", "-7", "3000000000", "12345678901234567890",
			"1.5", "1.50", "1234567890123456789012345678901234", "1.234567890123456789012345678901234", "1E+400", "true",
			"false", "null", "{}", "[]", "[ \"a\", null, { \"b\": [ 1, 2 ] } ]",
			"{ \"a.b\": 1, \"$set\": { \"$unset\": 2 }, \"_class\": \"java.lang.String\", \"_id\": 3 }",
			"{ \"\": 1, \"%\": 2, \"%$set\": 3 }", "{ \"list\": [ { \"$ref\": \"users\", \"$id\": \"1\" } ] }" })
	void readGivesTheValueOfTheMakeWhenTheValueIsAJsonValue(String value) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), value, null);

		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(GlobalVariableRequests.valueOf(read)).isEqualTo(GlobalVariableRequests.json(value));
	}

	@Test
	void readGivesTheValueOfTheMakeWhenTheValueHas100Levels() {
		LoggedInUser owner = logInAMember();
		String value = "[".repeat(100) + "]".repeat(100);
		String key = make(owner, GlobalVariableRequests.aName(), value, null);

		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(GlobalVariableRequests.valueOf(read)).isEqualTo(GlobalVariableRequests.json(value));
	}

	/** A make gives the revision number 1, so the test sets another revision number in the document. */
	@Test
	void readGivesTheStoredRevisionNumberInTheEtagWhenTheVariableHasAnotherRevisionNumber() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "5", null);
		setInTheDocument(key, "revision", 4L);

		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"4\"");
	}

	@Test
	void readGivesTheReadFormWithTheUsernameOfTheOwnerWhenTheTenantAdminReads() throws JSONException {
		LoggedInUser owner = logInAMember();
		String name = GlobalVariableRequests.aName();
		String key = make(owner, name, "\"Support\"", null);

		MvcTestResult read = GlobalVariableRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		assertThat(read).as("the read of the tenant admin").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals(readForm(key, name, null, owner), LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	/**
	 * The test compares the read of the global variable of another owner with a read of the same key after the global
	 * variable is gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void readGivesTheResponseOfAnUnknownKeyWhenTheVariableBelongsToAnotherUser() {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "\"Support\"", null);

		MvcTestResult readOfAnother = GlobalVariableRequests.read(mvc, other.sessionJwt(), key);

		long removed = mongo.getCollection(GlobalVariableRequests.COLLECTION).deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed global variables").isEqualTo(1);
		MvcTestResult readOfUnknown = GlobalVariableRequests.read(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(readOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(readOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(readOfAnother.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertThat(LoginRequests.bodyOf(readOfAnother)).as("the body").isEqualTo(LoginRequests.bodyOf(readOfUnknown));
	}

	@Test
	void readGivesNotFoundWhenNoVariableHasTheKey() {
		MvcTestResult read = GlobalVariableRequests.read(mvc, logInAMember().sessionJwt(), unknownKey());

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
	}

	/** The test moves the global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void readGivesNotFoundToTheOwnerAndToTheTenantAdminWhenTheVariableIsInAnotherTenant() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "5", null);
		setInTheDocument(key, "tenantId", "another-tenant");

		for (String sessionJwt : List.of(owner.sessionJwt(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))) {
			LoginRequests.assertProblem(GlobalVariableRequests.read(mvc, sessionJwt, key), HttpStatus.NOT_FOUND,
					NOT_FOUND);
		}
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void readNeedsASessionJwtAndNoRoleWhenTheOwnerReads() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "5", null);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult read = GlobalVariableRequests.read(mvc, withoutARole, key);
		MvcTestResult withoutASession = mvc.get().uri(GlobalVariableRequests.PATH + "/{key}", key).exchange();

		assertThat(read).as("the read without a role").hasStatusOk();
		assertThat(withoutASession).as("the read without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/**
	 * Makes a global variable and gives its key.
	 *
	 * @param description the description; {@code null} for a body without the field
	 */
	private String make(LoggedInUser owner, String name, String valueJson, String description) {
		ObjectNode body = GlobalVariableRequests.body(name, valueJson);
		if (description != null) {
			body.put("description", description);
		}
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	/** The read form of a global variable with the value {@code Support} for a reader with the access level admin. */
	private String readForm(String key, String name, String description, LoggedInUser owner) {
		UserDocument stored = mongo.findById(owner.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return """
				{
				  "key": "%s",
				  "name": "%s",
				  "value": "Support",
				  "description": %s,
				  "workflows": null,
				  "secret": false,
				  "addresses": null,
				  "owner": "%s",
				  "access": "admin"
				}
				""".formatted(key, name, description == null ? "null" : "\"" + description + "\"",
				stored.username());
	}

	/** Sets a field in the document of the global variable, for a state that no request of the tests gives. */
	private void setInTheDocument(String key, String field, Object value) {
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the changed documents").isEqualTo(1);
	}

	/** A key that no global variable has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
