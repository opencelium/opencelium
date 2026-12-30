package io.opencelium.core.variables.edit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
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

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner changes the name, the value or the description of a global variable with
 * {@code PATCH /api/global-variables/{key}} and the header {@code If-Match} with the revision number of a read. Only
 * the fields of the body change: the response has the status code 200, the read form of the changed global variable, and
 * the next revision number in the header {@code ETag}, and a read after the change gives the same. {@code null} is the
 * new value for {@code value}, and it removes the description.
 * <p>
 * Core refuses a change and keeps nothing in these cases, in this order:
 * <ol>
 * <li>404 for a key that no global variable of the tenant has, and for an OpenCelium user without an access level on
 * the global variable, with the same response; 403 for an access level below {@code edit}.</li>
 * <li>428 without {@code If-Match} or with {@code *}, and 412 for another revision number than the stored one or a weak
 * entity tag.</li>
 * <li>400 for a body that is not 1 JSON object, that has no field or that repeats a key in 1 object, 413 for a body
 * larger than 64 KB, where 1 KB is 1,024 bytes, and 400 for a field that breaks a rule, where {@code errors} names each
 * such field.</li>
 * <li>409 for a name in use in the tenant, not case-sensitive, also when the sender has no access to that global
 * variable. The response names no owner. A new case of the own name is no conflict.</li>
 * </ol>
 * No response of a refused change and no log line holds a value. The default admin of the setup is the tenant admin; the
 * other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GlobalVariableChangeTest {

	/** The largest body: 64 KB. */
	private static final int LIMIT_BYTES = 65_536;

	/** The header {@code ETag} of a new global variable. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NEW_VALUE = "{ \"value\": \"Sales\" }";

	private static final String NOT_FOUND = "global-variable-not-found";

	private static final String NAME_IN_USE = "global-variable-name-in-use";

	private static final String INVALID_FIELDS = "invalid-global-variable";

	private static final String INVALID_BODY = "invalid-global-variable-body";

	private static final String REVISION_REQUIRED = "revision-required";

	private static final String REVISION_MISMATCH = "revision-mismatch";

	private static final String SPRING_WEB = "org.springframework.web";

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableChangeTest.class, () -> dataDir);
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

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	/** The log level belongs to the JVM, so it must not stay for the next test. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(SPRING_WEB, null);
	}

	/** The global variable has an ACL entry for another OpenCelium user, which the change keeps too. */
	@Test
	void changeGivesTheNewValueAndTheNextEtagAndKeepsEachOtherFieldWhenTheOwnerChangesTheValue() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "\"Support\"", "The team of a new ticket.");
		setTheEntryOf(logInAMember(), "view", key);
		Read before = read(owner.sessionJwt(), key);
		assertThat(before.etag()).as("the header ETag before the change").isEqualTo(FIRST_ETAG);
		Document storedBefore = storedVariable(key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, NEW_VALUE);

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertChangedValue(change, owner.sessionJwt(), key, with(before, "value", "\"Sales\""));
		Document storedAfter = storedVariable(key);
		assertThat(storedAfter.getString("valueId")).as("the stored value ID")
			.isNotEmpty()
			.isNotEqualTo(storedBefore.getString("valueId"));
		assertThat(withoutTheValueItsIdAndTheRevision(storedAfter)).as("the other stored fields")
			.isEqualTo(withoutTheValueItsIdAndTheRevision(storedBefore));
	}

	@Test
	void changeGivesANewValueIdWhenTheValueEqualsTheStoredValue() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "\"Support\"", null);
		String valueIdBefore = storedVariable(key).getString("valueId");

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"value\": \"Support\" }");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(storedVariable(key).getString("valueId")).as("the stored value ID")
			.isNotEmpty()
			.isNotEqualTo(valueIdBefore);
	}

	/** The value has keys with a meaning for the database, and a number whose last digit is a zero. */
	@Test
	void changeGivesTheNewNameAndDescriptionAndKeepsTheValueWhenTheBodyHasNoValue() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(),
				"{ \"a.b\": 1.50, \"$set\": { \"$unset\": 2 }, \"_class\": \"java.lang.String\" }", null);
		Read before = read(owner.sessionJwt(), key);
		Document storedBefore = storedVariable(key);
		String name = GlobalVariableRequests.aName();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"name\": \"" + name + "\", \"description\": \"The team of the tests.\" }");

		assertThat(change).as("the change").hasStatusOk();
		assertChanged(change, owner.sessionJwt(), key, with(
				with(before, "name", "\"" + name + "\""), "description", "\"The team of the tests.\""));
		Document storedAfter = storedVariable(key);
		assertThat(storedAfter.get("value")).as("the stored value").isEqualTo(storedBefore.get("value"));
		assertThat(storedAfter.getString("valueId")).as("the stored value ID")
			.isNotEmpty()
			.isEqualTo(storedBefore.getString("valueId"));
	}

	@Test
	void changeKeepsTheValueNullWhenTheBodyHasNoValue() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "null", null);
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"description\": \"No team.\" }");

		assertThat(change).as("the change").hasStatusOk();
		assertChanged(change, owner.sessionJwt(), key, with(before, "description", "\"No team.\""));
	}

	@Test
	void changeRemovesTheDescriptionAndKeepsTheOtherFieldsWhenTheBodyGivesNullForTheDescription() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "\"Support\"", "The team of a new ticket.");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"description\": null }");

		assertThat(change).as("the change").hasStatusOk();
		assertChanged(change, owner.sessionJwt(), key, with(before, "description", "null"));
	}

	/** The value before the change is an object, so no part of it can stay. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("jsonValues")
	void changeGivesTheNewValueInAReadWhenTheValueIsAJsonValueInTheLimits(String form, String value) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName(), "{ \"team\": \"Support\", \"a\": { \"b\": 1 } }",
				"The team of a new ticket.");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"value\": " + value + " }");

		assertThat(change).as("the change").hasStatusOk();
		assertChangedValue(change, owner.sessionJwt(), key, with(before, "value", value));
	}

	static Stream<Arguments> jsonValues() {
		return Stream.of(arguments("null", "null"), arguments("an empty text", "\"\""), arguments("false", "false"),
				arguments("a whole number", "3000000000"), arguments("a zero as the last digit", "1.50"),
				arguments("34 digits", "1.234567890123456789012345678901234"), arguments("an empty object", "{}"),
				arguments("a list", "[ \"a\", null, { \"b\": [ 1, 2 ] } ]"),
				arguments("an object with an equal key", "{ \"a\": { \"c\": 2 } }"),
				arguments("a key with a dot", "{ \"a.b\": 1 }"),
				arguments("a key with a dollar sign", "{ \"$set\": { \"$unset\": 2 } }"),
				arguments("the key _class", "{ \"_class\": \"java.lang.String\" }"),
				arguments("an empty key and a key with a percent sign", "{ \"\": 1, \"%\": 2, \"%$set\": 3 }"),
				arguments("100 levels", "[".repeat(100) + "]".repeat(100)));
	}

	@Test
	void changeGivesTheNextRevisionNumberEachTimeWhenTheOwnerChangesTheVariableTwoTimes() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());

		MvcTestResult first = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, NEW_VALUE);
		MvcTestResult second = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG,
				"{ \"value\": \"Billing\" }");

		assertThat(first).as("the first change").hasStatusOk();
		assertThat(second).as("the second change").hasStatusOk();
		assertThat(second.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the second change")
			.containsExactly("\"3\"");
		Read after = read(owner.sessionJwt(), key);
		assertThat(after.etag()).as("the header ETag of the read").isEqualTo("\"3\"");
		assertThat(after.body().get("value")).as("the value").isEqualTo(GlobalVariableRequests.json("\"Billing\""));
	}

	/** Each body breaks 1 rule, so the response has 1 error only. Each body also has a correct new field or value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsThatBreakARule")
	void changeGivesInvalidGlobalVariableNamingTheFieldAndKeepsNothingWhenAFieldBreaksARule(String form, String field,
			String problem, String template, CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);
		String marker = marker();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				template.replace("MARKER", marker));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(change)).as("the errors").hasSize(1).containsExactly(error(field, problem));
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	static Stream<Arguments> fieldsThatBreakARule() {
		return Stream.of(
				arguments("a name that is null", "name", "missing-field", "{ \"name\": null, \"value\": \"MARKER\" }"),
				arguments("a name with a digit first", "name", "wrong-form",
						"{ \"name\": \"1team\", \"value\": \"MARKER\" }"),
				arguments("a value of 101 levels", "value", "outside-limits",
						"{ \"value\": " + "[".repeat(101) + "\"MARKER\"" + "]".repeat(101) + " }"),
				arguments("a number of 35 digits in the value", "value", "outside-limits",
						"{ \"value\": [ \"MARKER\", 12345678901234567890123456789012345 ] }"),
				arguments("a number in the value that the database changes", "value", "outside-limits",
						"{ \"value\": [ \"MARKER\", 1E+6144 ] }"),
				arguments("a key with the character U+0000 in the value", "value", "control-character",
						"{ \"value\": { \"a\\u0000b\": \"MARKER\" } }"),
				arguments("half of a surrogate pair in the value", "value", "wrong-form",
						"{ \"value\": [ \"MARKER\", \"x\\ud83d\" ] }"),
				arguments("a description of 1,001 characters", "description", "outside-limits",
						"{ \"description\": \"" + "d".repeat(1_001) + "\", \"value\": \"MARKER\" }"),
				arguments("a field with another name", "colour", "unknown-field",
						"{ \"value\": \"Sales\", \"colour\": \"MARKER\" }"),
				arguments("an owner", "owner", "unknown-field", "{ \"value\": \"MARKER\", \"owner\": \"bob\" }"));
	}

	@Test
	void changeNamesEachFieldAndKeepsNothingWhenThreeFieldsBreakARule() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"name\": \"1team\", \"value\": \"Sales\", \"description\": 42, \"colour\": \"red\" }");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(change)).as("the errors")
			.containsExactlyInAnyOrder(error("name", "wrong-form"), error("description", "wrong-type"),
					error("colour", "unknown-field"));
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** A change has 1 field or more. The body has no field that an entry of {@code errors} can name. */
	@Test
	void changeGivesInvalidBodyAndKeepsNothingWhenTheBodyIsAnEmptyObject() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, "{}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_BODY);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The marker is a part of each body with a value, and in 1 body it has no quotes, so the JSON parser stops at it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatCoreCannotRead")
	void changeGivesInvalidBodyAndKeepsNothingWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String form, String template,
			CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);
		String marker = marker();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				template.replace("MARKER", marker));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_BODY);
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	static Stream<Arguments> bodiesThatCoreCannotRead() {
		return Stream.of(arguments("the value 2 times", "{ \"value\": \"a\", \"value\": \"MARKER\" }"),
				arguments("a key 2 times in the value", "{ \"value\": [ { \"a\": 1, \"a\": \"MARKER\" } ] }"),
				arguments("a value without quotes", "{ \"value\": MARKER }"),
				arguments("a list", "[ { \"value\": \"MARKER\" } ]"), arguments("the value null", "null"),
				arguments("no body", ""));
	}

	@Test
	void changeGivesTheNewValueWhenTheBodyHas64Kb() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		String body = bodyOfSize(LIMIT_BYTES);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner.sessionJwt(), key).body().get("value")).as("the value")
			.isEqualTo(GlobalVariableRequests.json(body).get("value"));
	}

	@Test
	void changeGivesBodyTooLargeAndKeepsNothingWhenTheBodyIsOneByteLargerThan64Kb() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				bodyOfSize(LIMIT_BYTES + 1));

		LoginRequests.assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@Test
	void changeGivesUnsupportedMediaTypeAndKeepsNothingWhenTheMediaTypeIsNotJson() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				MediaType.TEXT_PLAIN, NEW_VALUE);

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The name is unique in the tenant, so a global variable that the sender has no access to counts too. */
	@Test
	void changeGivesNameInUseWithoutTheOwnerAndKeepsNothingWhenAnotherVariableOfTheTenantHasTheNameInAnyCase(
			CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String ownName = GlobalVariableRequests.aName();
		make(owner, ownName);
		String nameOfTheOther = GlobalVariableRequests.aName();
		String valueOfTheOther = marker();
		String keyOfTheOther = make(other, nameOfTheOther, "\"" + valueOfTheOther + "\"", null);
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		for (String inUse : List.of(ownName, nameOfTheOther, nameOfTheOther.toUpperCase(Locale.ROOT),
				nameOfTheOther.toLowerCase(Locale.ROOT))) {
			String refused = marker();
			MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
					"{ \"name\": \"" + inUse + "\", \"value\": \"" + refused + "\" }");

			LoginRequests.assertProblem(change, HttpStatus.CONFLICT, NAME_IN_USE);
			assertThat(LoginRequests.bodyOf(change)).as("the response").doesNotContain(usernameOf(other))
				.doesNotContain(other.userId())
				.doesNotContain(keyOfTheOther)
				.doesNotContain(valueOfTheOther)
				.doesNotContain(refused);
			assertThat(output.getAll()).as("the log").doesNotContain(refused);
		}
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@Test
	void changeGivesTheNameAndTheNewValueWhenTheBodyHasTheOwnNameInTheSameCaseOrInAnotherCase() {
		LoggedInUser owner = logInAMember();
		String name = GlobalVariableRequests.aName();
		String key = make(owner, name);
		Read before = read(owner.sessionJwt(), key);
		String inUpperCase = name.toUpperCase(Locale.ROOT);

		MvcTestResult sameCase = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"name\": \"" + name + "\", \"value\": \"Sales\" }");
		MvcTestResult otherCase = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG,
				"{ \"name\": \"" + inUpperCase + "\" }");

		assertThat(sameCase).as("the change with the same name").hasStatusOk();
		assertThat(otherCase).as("the change of the case of the name").hasStatusOk();
		assertThat(read(owner.sessionJwt(), key).body()).as("the read after the 2 changes")
			.isEqualTo(with(with(before, "value", "\"Sales\""), "name", "\"" + inUpperCase + "\"").body());
	}

	@Test
	void changeMakesTheOldNameAvailableAndTheNewNameNotWhenTheOwnerChangesTheName() {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String oldName = GlobalVariableRequests.aName();
		String newName = GlobalVariableRequests.aName();
		String key = make(owner, oldName);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"name\": \"" + newName + "\" }");

		assertThat(change).as("the change").hasStatusOk();
		LoginRequests.assertProblem(GlobalVariableRequests.make(mvc, other.sessionJwt(),
				GlobalVariableRequests.body(newName.toLowerCase(Locale.ROOT), "5").toString()), HttpStatus.CONFLICT,
				NAME_IN_USE);
		assertThat(make(other, oldName)).as("the key of the global variable with the old name").isNotEqualTo(key);
	}

	/** The second change has the revision number of the read before the first change. */
	@Test
	void changeGivesRevisionMismatchAndKeepsTheFirstChangeWhenIfMatchIsTheRevisionBeforeAnotherChange() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, NEW_VALUE))
			.as("the first change")
			.hasStatusOk();
		Read afterFirst = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"value\": \"Billing\" }");

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertThat(afterFirst.etag()).as("the header ETag after the first change").isEqualTo(SECOND_ETAG);
		assertUnchanged(owner.sessionJwt(), key, afterFirst);
	}

	/** Core compares strongly: a weak entity tag of the stored revision number is no match. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "W/\"1\"", "\"2\"" })
	void changeGivesRevisionMismatchAndKeepsNothingWhenIfMatchIsNotTheStrongEtagOfTheStoredRevision(String ifMatch) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, ifMatch, NEW_VALUE);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** 2 header lines have the same meaning as a list in 1 line, and a list names no revision number. */
	@Test
	void changeGivesRevisionMismatchAndKeepsNothingWhenTheRequestHasTheHeaderIfMatchTwoTimes() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = mvc.patch()
			.uri(GlobalVariableRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.IF_MATCH, FIRST_ETAG, SECOND_ETAG)
			.contentType(MediaType.APPLICATION_JSON)
			.content(NEW_VALUE)
			.exchange();

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = "*")
	void changeGivesRevisionRequiredAndKeepsNothingWhenTheRequestHasNoIfMatchOrAStar(String ifMatch) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, ifMatch, NEW_VALUE);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** With the stored revision number, the same body gets 409, so only the order of the checks decides. */
	@Test
	void changeExaminesIfMatchBeforeTheNameWhenTheNameIsInUse() {
		LoggedInUser owner = logInAMember();
		String inUse = GlobalVariableRequests.aName();
		make(owner, inUse);
		String key = make(owner, GlobalVariableRequests.aName());
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, NEW_VALUE))
			.as("the first change")
			.hasStatusOk();
		Read before = read(owner.sessionJwt(), key);
		String body = "{ \"name\": \"" + inUse + "\" }";

		LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, body),
				HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, null, body),
				HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED);
		LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG, body),
				HttpStatus.CONFLICT, NAME_IN_USE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedBodies")
	void changeExaminesIfMatchBeforeTheBodyWhenCoreRefusesTheBody(String form, String body) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, "\"7\"", body),
				HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
		LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, null, body),
				HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	static Stream<Arguments> refusedBodies() {
		return Stream.of(arguments("a field that breaks a rule", "{ \"name\": \"1team\" }"),
				arguments("an unknown field", "{ \"value\": \"Sales\", \"colour\": \"red\" }"),
				arguments("a key 2 times", "{ \"value\": 1, \"value\": 2 }"),
				arguments("a body larger than 64 KB", bodyOfSize(LIMIT_BYTES + 1)));
	}

	@Test
	void changeExaminesTheFieldsBeforeTheNameInUseWhenAnotherFieldBreaksARule() {
		LoggedInUser owner = logInAMember();
		String inUse = GlobalVariableRequests.aName();
		make(owner, inUse);
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"name\": \"" + inUse + "\", \"description\": 42 }");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(change)).as("the errors").containsExactly(error("description", "wrong-type"));
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The 404 comes before the header {@code If-Match} and before the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource({ "correctBody", "refusedBodies" })
	void changeGivesNotFoundWhenNoVariableHasTheKey(String form, String body) {
		LoggedInUser sender = logInAMember();

		for (String ifMatch : Arrays.asList(FIRST_ETAG, null)) {
			MvcTestResult change = GlobalVariableRequests.change(mvc, sender.sessionJwt(), unknownKey(), ifMatch,
					body);

			LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND);
			assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		}
	}

	static Stream<Arguments> correctBody() {
		return Stream.of(arguments("a correct body", NEW_VALUE));
	}

	/**
	 * The test compares the change of the global variable of another owner with a change of the same key after the
	 * global variable is gone, so that the 2 responses can be equal in each byte.
	 */
	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = FIRST_ETAG)
	void changeGivesTheResponseOfAnUnknownKeyAndKeepsNothingWhenTheVariableBelongsToAnotherUser(String ifMatch) {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult changeOfAnother = GlobalVariableRequests.change(mvc, other.sessionJwt(), key, ifMatch,
				NEW_VALUE);

		LoginRequests.assertProblem(changeOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(changeOfAnother.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertUnchanged(owner.sessionJwt(), key, before);
		long removed = mongo.getCollection(GlobalVariableRequests.COLLECTION).deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed global variables").isEqualTo(1);
		MvcTestResult changeOfUnknown = GlobalVariableRequests.change(mvc, other.sessionJwt(), key, ifMatch,
				NEW_VALUE);
		LoginRequests.assertProblem(changeOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
	}

	/** The test moves the global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void changeGivesNotFoundToTheOwnerAndToTheTenantAdminAndKeepsNothingWhenTheVariableIsInAnotherTenant() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		setInTheDocument(key, "tenantId", "another-tenant");
		Document before = storedVariable(key);

		for (String sessionJwt : List.of(owner.sessionJwt(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))) {
			LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, sessionJwt, key, FIRST_ETAG, NEW_VALUE),
					HttpStatus.NOT_FOUND, NOT_FOUND);
		}

		assertThat(storedVariable(key)).as("the global variable of the other tenant").isEqualTo(before);
	}

	/** The read form names the owner of the global variable, and not the sender of the change. */
	@Test
	void changeGivesTheNewValueAndKeepsTheOwnerWhenTheTenantAdminChangesAVariableOfAnotherOwner() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, NEW_VALUE);

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertChangedValue(change, owner.sessionJwt(), key, with(before, "value", "\"Sales\""));
	}

	/** The response shows the access level of the sender, and the read of the owner shows the one of the owner. */
	@Test
	void changeGivesTheNewValueAndTheAccessLevelOfTheSenderWhenTheSenderHasAnAclEntryOfEdit() {
		LoggedInUser owner = logInAMember();
		LoggedInUser sender = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		setTheEntryOf(sender, "edit", key);
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, NEW_VALUE);

		assertThat(change).as("the change").hasStatusOk();
		assertChangedValue(change, sender.sessionJwt(), key,
				with(with(before, "value", "\"Sales\""), "access", "\"edit\""));
		assertThat(read(owner.sessionJwt(), key).body()).as("the read of the owner")
			.isEqualTo(with(before, "value", "\"Sales\"").body());
	}

	/** The second request has no {@code If-Match} and an unknown field: the access comes before the 2 of them. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void changeGivesAccessDeniedAndKeepsNothingWhenTheAccessLevelOfTheSenderIsBelowEdit(String level) {
		LoggedInUser owner = logInAMember();
		LoggedInUser sender = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		setTheEntryOf(sender, level, key);
		Read before = read(owner.sessionJwt(), key);

		LoginRequests.assertProblem(
				GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, NEW_VALUE),
				HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(
				GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, null, "{ \"colour\": \"red\" }"),
				HttpStatus.FORBIDDEN, "access-denied");
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void changeNeedsASessionJwtAndNoRoleWhenTheOwnerChangesTheValue() {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		Read before = read(owner.sessionJwt(), key);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult withoutASession = mvc.patch()
			.uri(GlobalVariableRequests.PATH + "/{key}", key)
			.header(HttpHeaders.IF_MATCH, FIRST_ETAG)
			.contentType(MediaType.APPLICATION_JSON)
			.content(NEW_VALUE)
			.exchange();

		assertThat(withoutASession).as("the change without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(GlobalVariableRequests.change(mvc, withoutARole, key, FIRST_ETAG, NEW_VALUE))
			.as("the change without a role")
			.hasStatusOk();
	}

	/** The write itself examines the revision number, so no check before it can let the 2 changes through. */
	@Test
	void changeKeepsOneChangeWhenTwoChangesWithTheSameRevisionNumberRunAtTheSameTime() throws Exception {
		LoggedInUser owner = logInAMember();

		for (int round = 0; round < 10; round++) {
			String key = make(owner, GlobalVariableRequests.aName());

			List<MvcTestResult> results = atTheSameTime(
					() -> GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
							"{ \"value\": \"first\" }"),
					() -> GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
							"{ \"value\": \"second\" }"));

			LoginRequests.assertProblem(theOnlyRefusedOf(results, HttpStatus.PRECONDITION_FAILED),
					HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH);
			String kept = results.getFirst().getResponse().getStatus() == HttpStatus.OK.value() ? "\"first\""
					: "\"second\"";
			Read after = read(owner.sessionJwt(), key);
			assertThat(after.etag()).as("the header ETag after the 2 changes").isEqualTo(SECOND_ETAG);
			assertThat(after.body().get("value")).as("the value").isEqualTo(GlobalVariableRequests.json(kept));
		}
	}

	/** The database keeps the names unique, so no check before the write can let 2 global variables through. */
	@Test
	void changeKeepsOneNameWhenTwoVariablesGetTheSameNameAtTheSameTime() throws Exception {
		LoggedInUser first = logInAMember();
		LoggedInUser second = logInAMember();

		for (int round = 0; round < 10; round++) {
			String keyOfTheFirst = make(first, GlobalVariableRequests.aName());
			String keyOfTheSecond = make(second, GlobalVariableRequests.aName());
			String name = GlobalVariableRequests.aName();

			List<MvcTestResult> results = atTheSameTime(
					() -> GlobalVariableRequests.change(mvc, first.sessionJwt(), keyOfTheFirst, FIRST_ETAG,
							"{ \"name\": \"" + name.toUpperCase(Locale.ROOT) + "\" }"),
					() -> GlobalVariableRequests.change(mvc, second.sessionJwt(), keyOfTheSecond, FIRST_ETAG,
							"{ \"name\": \"" + name.toLowerCase(Locale.ROOT) + "\" }"));

			LoginRequests.assertProblem(theOnlyRefusedOf(results, HttpStatus.CONFLICT), HttpStatus.CONFLICT,
					NAME_IN_USE);
		}
	}

	/**
	 * An operator can set the loggers of Spring to TRACE, and Spring then writes the text of a body to the log. The text
	 * of a body of bytes is the hexadecimal or the decimal number of each byte, which depends on the version of Spring,
	 * and a person can change these numbers back into the value. The second change does not name the value, but its
	 * response has it.
	 */
	@Test
	void changeShowsNoValueInTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		String key = make(owner, GlobalVariableRequests.aName());
		String marker = marker();
		logging.setLogLevel(SPRING_WEB, LogLevel.TRACE);

		MvcTestResult ofTheValue = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"value\": { \"text\": \"" + marker + "\", \"list\": [ \"" + marker + "\" ] } }");
		MvcTestResult ofTheDescription = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG,
				"{ \"description\": \"The team of the tests.\" }");

		assertThat(ofTheValue).as("the change of the value").hasStatusOk();
		assertThat(ofTheDescription).as("the change of the description").hasStatusOk();
		assertThat(LoginRequests.bodyOf(ofTheDescription)).as("the response of the second change").contains(marker);
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		assertThat(output.getAll()).as("the log").doesNotContain(marker)
			.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(marker))
			.doesNotContain(Bytes.asDecimalNumbers(marker));
	}

	/**
	 * The change gives the read form and the second revision number, and a read after it with the session JWT gives the
	 * same.
	 */
	private void assertChanged(MvcTestResult change, String sessionJwt, String key, Read expected) {
		assertChanged(change, expected, sessionJwt, key, expected);
	}

	/** As {@link #assertChanged}, but the change also tells that no connector waits. */
	private void assertChangedValue(MvcTestResult change, String sessionJwt, String key, Read expected) {
		assertChanged(change, with(expected, "waiting", "{ \"connectors\": [], \"hidden\": 0 }"), sessionJwt, key,
				expected);
	}

	private void assertChanged(MvcTestResult change, Read expectedChange, String sessionJwt, String key,
			Read expected) {
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertThat(GlobalVariableRequests.json(LoginRequests.bodyOf(change))).as("the body of the change")
			.isEqualTo(expectedChange.body());
		Read after = read(sessionJwt, key);
		assertThat(after.etag()).as("the header ETag of the read after the change").isEqualTo(SECOND_ETAG);
		assertThat(after.body()).as("the read after the change").isEqualTo(expected.body());
	}

	/** The read gives the same read form and the same header {@code ETag} as the read before the refused change. */
	private void assertUnchanged(String sessionJwt, String key, Read before) {
		assertThat(read(sessionJwt, key)).as("the read after the refused change").isEqualTo(before);
	}

	/** The read of the global variable, which must succeed with 1 header {@code ETag}. */
	private Read read(String sessionJwt, String key) {
		MvcTestResult read = GlobalVariableRequests.read(mvc, sessionJwt, key);
		assertThat(read).as("the read of the global variable").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(GlobalVariableRequests.json(LoginRequests.bodyOf(read)), etags.getFirst());
	}

	/** The read with 1 field of its body set to the JSON value; each other field stays as it is. */
	private static Read with(Read read, String field, String valueJson) {
		ObjectNode body = (ObjectNode) read.body().deepCopy();
		body.set(field, GlobalVariableRequests.json(valueJson));
		return new Read(body, read.etag());
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a global variable with the name and the value {@code Support}, and gives its key. */
	private String make(LoggedInUser owner, String name) {
		return make(owner, name, "\"Support\"", null);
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

	/** Gives the global variable 1 ACL entry with the access level for the OpenCelium user, and no other ACL entry. */
	private void setTheEntryOf(LoggedInUser user, String level, String key) {
		setInTheDocument(key, "acl",
				List.of(new Document("kind", "user").append("userId", user.userId()).append("level", level)));
	}

	/** Sets a field in the document of the global variable, for a state that no request of the tests gives. */
	private void setInTheDocument(String key, String field, Object value) {
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the changed documents").isEqualTo(1);
	}

	/** The document of the global variable, which must exist: the key is the document ID. */
	private Document storedVariable(String key) {
		Document stored = mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored global variable %s", key).isNotNull();
		return stored;
	}

	private static Document withoutTheValueItsIdAndTheRevision(Document stored) {
		Document others = new Document(stored);
		others.remove("value");
		others.remove("valueId");
		others.remove("revision");
		return others;
	}

	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** Sends the 2 requests at the same time, and gives their responses in the same order. */
	private static List<MvcTestResult> atTheSameTime(Callable<MvcTestResult> first, Callable<MvcTestResult> second)
			throws Exception {
		CyclicBarrier together = new CyclicBarrier(2);
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<MvcTestResult> ofTheFirst = threads.submit(afterTheOther(together, first));
			Future<MvcTestResult> ofTheSecond = threads.submit(afterTheOther(together, second));
			return List.of(ofTheFirst.get(60, TimeUnit.SECONDS), ofTheSecond.get(60, TimeUnit.SECONDS));
		}
	}

	/** The request, which starts only when the other thread is at the barrier too. */
	private static Callable<MvcTestResult> afterTheOther(CyclicBarrier together, Callable<MvcTestResult> request) {
		return () -> {
			together.await(30, TimeUnit.SECONDS);
			return request.call();
		};
	}

	/** The refused response of 2 responses: 1 has the status code 200, and the other one the given status code. */
	private static MvcTestResult theOnlyRefusedOf(List<MvcTestResult> results, HttpStatus status) {
		assertThat(results).as("the status codes of the 2 changes")
			.extracting(result -> result.getResponse().getStatus())
			.containsExactlyInAnyOrder(HttpStatus.OK.value(), status.value());
		return results.stream()
			.filter(result -> result.getResponse().getStatus() == status.value())
			.findFirst()
			.orElseThrow();
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult change) {
		return JsonPath.read(LoginRequests.bodyOf(change), "$.errors[*]");
	}

	/** An entry of {@code errors}: the name of the field and the problem code, and no other field. */
	private static Map<String, Object> error(String field, String problem) {
		return Map.of("field", field, "problem", problem);
	}

	/** A body of a change that keeps all rules, with a value of so many characters that the body has the size. */
	private static String bodyOfSize(int bytes) {
		int withoutTheValue = "{\"value\":\"\"}".length();
		String body = "{\"value\":\"" + "x".repeat(bytes - withoutTheValue) + "\"}";
		assertThat(body.getBytes(StandardCharsets.UTF_8)).as("the body").hasSize(bytes);
		return body;
	}

	/** A key that no global variable has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		byte[] bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

	/**
	 * A read of a global variable.
	 *
	 * @param body the read form, with each digit of a number
	 * @param etag the value of the header {@code ETag}, for example {@code "1"} with the quotes
	 */
	private record Read(JsonNode body, String etag) {

	}

}
