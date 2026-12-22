package io.opencelium.core.variables.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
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

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user makes a global variable with {@code POST /api/global-variables}. A name and a value are
 * sufficient; the description is optional. The response has the status code 201, the read form of the new global
 * variable with its key, and the revision number 1 in the header {@code ETag}. The sender is the owner, and the new
 * global variable has no ACL entry. The make needs the role {@code MEMBER} or {@code ADMIN}.
 * <p>
 * The name is unique in the tenant, not case-sensitive. A name in use gets the status code 409, also when the sender
 * has no access to that global variable and when 2 makes run at the same time, and the response names no owner. A
 * field that breaks a rule gets 400, and {@code errors} names each such field. A field that a global variable does not
 * have is such a field. A body that is not 1 JSON object, or that repeats a key in 1 object, gets 400, and a body
 * larger than 64 KB, where 1 KB is 1,024 bytes, gets 413. A deleted sender gets 401. Core keeps nothing for a refused
 * make, and no response of a refused make and no log line holds the value.
 * <p>
 * An entry of {@code errors} has the name of the field in {@code field} and a problem code in {@code problem}, for
 * example {@code missing-field}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GlobalVariableMakeTest {

	/** The largest body: 64 KB. */
	private static final int LIMIT_BYTES = 65_536;

	private static final String NAME_IN_USE = "global-variable-name-in-use";

	private static final String INVALID_FIELDS = "invalid-global-variable";

	private static final String INVALID_BODY = "invalid-global-variable-body";

	private static final String SPRING_WEB = "org.springframework.web";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableMakeTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	/** The log level belongs to the JVM, so it must not stay for the next test. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(SPRING_WEB, null);
	}

	@Test
	void makeGivesCreatedWithTheReadFormTheFirstEtagAndTheSenderAsOwnerWhenTheBodyHasEachField()
			throws JSONException {
		LoggedInUser sender = logInAMember();
		String name = GlobalVariableRequests.aName();
		ObjectNode body = GlobalVariableRequests.body(name, "\"Support\"");
		body.put("description", "The team of a new ticket.");

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());

		String key = GlobalVariableRequests.keyOf(make);
		assertThat(make).as("the make").hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(make.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "%s",
				  "value": "Support",
				  "description": "The team of a new ticket.",
				  "owner": "%s",
				  "access": "admin"
				}
				""".formatted(key, name, usernameOf(sender)), LoginRequests.bodyOf(make), JSONCompareMode.STRICT);
		Document stored = storedVariable(key);
		assertThat(stored.getString("owner")).as("the stored owner").isEqualTo(sender.userId());
		assertThat(stored.get("acl")).as("the stored ACL entries").isEqualTo(List.of());
		assertThat(stored.getString("tenantId")).as("the stored tenant").isEqualTo("self-host-tenant");
	}

	/** A JSON {@code null} in an optional field means that the body does not give the field. */
	@Test
	void makeGivesTheDescriptionNullWhenTheBodyHasNoDescriptionOrNull() {
		LoggedInUser sender = logInAMember();
		ObjectNode withNull = GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5");
		withNull.putNull("description");

		MvcTestResult missing = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5").toString());
		MvcTestResult asNull = GlobalVariableRequests.make(mvc, sender.sessionJwt(), withNull.toString());

		for (MvcTestResult make : List.of(missing, asNull)) {
			GlobalVariableRequests.keyOf(make);
			assertThat(make).bodyJson().hasPath("$.description");
			assertThat(make).bodyJson().extractingPath("$.description").as("the description").isNull();
		}
	}

	@Test
	void makeGivesCreatedWithTheFieldsWhenTheNameAndTheDescriptionHaveTheirLargestLength() {
		LoggedInUser sender = logInAMember();
		String name = "n".repeat(100);
		String description = "d".repeat(1_000);
		ObjectNode body = GlobalVariableRequests.body(name, "null");
		body.put("description", description);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());

		GlobalVariableRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.name").isEqualTo(name);
		assertThat(make).bodyJson().extractingPath("$.description").isEqualTo(description);
	}

	@Test
	void makeGivesAnotherKeyWhenTheSenderMakesASecondVariable() {
		LoggedInUser sender = logInAMember();

		String first = make(sender, GlobalVariableRequests.aName());
		String second = make(sender, GlobalVariableRequests.aName());

		assertThat(second).isNotEqualTo(first);
		assertThat(variablesOf(sender)).as("the global variables of the sender").isEqualTo(2);
	}

	/** The body breaks 1 rule, so the response has 1 error only. The value of each body has the marker. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsThatBreakARule")
	void makeGivesInvalidGlobalVariableNamingTheFieldAndKeepsNothingWhenAFieldBreaksARule(String form, String field,
			String problem, Consumer<ObjectNode> change, CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		String marker = marker();
		ObjectNode body = GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"" + marker + "\"");
		change.accept(body);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(make)).as("the errors").hasSize(1).containsExactly(error(field, problem));
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** The fields {@code workflows}, {@code secret} and {@code addresses} are unknown, because core does not use them. */
	static Stream<Arguments> fieldsThatBreakARule() {
		return Stream.of(arguments("no name", "name", "missing-field", change(body -> body.remove("name"))),
				arguments("a name that is null", "name", "missing-field", change(body -> body.putNull("name"))),
				arguments("an empty name", "name", "outside-limits", change(body -> body.put("name", ""))),
				arguments("a name of 101 characters", "name", "outside-limits",
						change(body -> body.put("name", "n".repeat(101)))),
				arguments("a name with a digit first", "name", "wrong-form",
						change(body -> body.put("name", "1team"))),
				arguments("a name with a dot", "name", "wrong-form", change(body -> body.put("name", "default.team"))),
				arguments("a name that is no text", "name", "wrong-type", change(body -> body.put("name", 42))),
				arguments("no value", "value", "missing-field", change(body -> body.remove("value"))),
				arguments("a value of 101 levels", "value", "outside-limits",
						change(body -> body.set("value", inLists(body.get("value"), 101)))),
				arguments("a number of 35 digits in the value", "value", "outside-limits",
						change(body -> body.set("value", GlobalVariableRequests.json("[ " + body.get("value")
								+ ", 12345678901234567890123456789012345 ]")))),
				arguments("a number in the value that is too large for the database", "value", "outside-limits",
						change(body -> body.set("value",
								GlobalVariableRequests.json("[ " + body.get("value") + ", 1E+7000 ]")))),
				arguments("a number in the value that the database changes", "value", "outside-limits",
						change(body -> body.set("value",
								GlobalVariableRequests.json("[ " + body.get("value") + ", 1E+6144 ]")))),
				arguments("a key with the character U+0000 in the value", "value", "control-character",
						change(body -> body.set("value",
								GlobalVariableRequests.json("{ \"a\\u0000b\": " + body.get("value") + " }")))),
				arguments("a description of 1,001 characters", "description", "outside-limits",
						change(body -> body.put("description", "d".repeat(1_001)))),
				arguments("a description that is no text", "description", "wrong-type",
						change(body -> body.put("description", 42))),
				arguments("a field with another name", "colour", "unknown-field",
						change(body -> body.put("colour", "red"))),
				arguments("a workflow limit", "workflows", "unknown-field",
						change(body -> body.set("workflows", GlobalVariableRequests.json("[ \"4d1e90\" ]")))),
				arguments("the field secret", "secret", "unknown-field", change(body -> body.put("secret", true))),
				arguments("addresses", "addresses", "unknown-field", change(body -> body.set("addresses",
						GlobalVariableRequests.json("[ \"https://chat.example.com\" ]")))));
	}

	/** UTF-8 has no form for half of a surrogate pair, so only a JSON escape can put one into a body. */
	@Test
	void makeNamesTheValueAndTheDescriptionAndKeepsNothingWhenTheyHaveHalfOfASurrogatePair() {
		LoggedInUser sender = logInAMember();
		String body = """
				{ "name": "%s", "value": { "a": "x\\ud83d" }, "description": "\\ude00" }
				""".formatted(GlobalVariableRequests.aName());

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(make)).as("the errors")
			.containsExactly(error("value", "wrong-form"), error("description", "wrong-form"));
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
	}

	@Test
	void makeNamesEachFieldWhenFourFieldsBreakARule() {
		LoggedInUser sender = logInAMember();
		ObjectNode body = GlobalVariableRequests.body("1team", "5");
		body.remove("value");
		body.put("description", 42);
		body.put("colour", "red");

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(make)).as("the errors")
			.containsExactlyInAnyOrder(error("name", "wrong-form"), error("value", "missing-field"),
					error("description", "wrong-type"), error("colour", "unknown-field"));
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
	}

	/** The marker is a part of each body, and in 1 body it has no quotes, so the JSON parser stops at it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatCoreRefuses")
	void makeGivesInvalidBodyAndKeepsNothingWhenTheBodyRepeatsAKeyOrIsNoJsonObject(String form, String template,
			CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		String marker = marker();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				template.replace("MARKER", marker));

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_BODY);
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	static Stream<Arguments> bodiesThatCoreRefuses() {
		return Stream.of(
				arguments("the value 2 times", "{ \"name\": \"twice\", \"value\": \"a\", \"value\": \"MARKER\" }"),
				arguments("a key 2 times in the value",
						"{ \"name\": \"twice\", \"value\": [ { \"a\": 1, \"a\": \"MARKER\" } ] }"),
				arguments("a value without quotes", "{ \"name\": \"open\", \"value\": MARKER }"),
				arguments("a list", "[ { \"name\": \"list\", \"value\": \"MARKER\" } ]"),
				arguments("a text after the object", "{ \"name\": \"after\", \"value\": 1 } \"MARKER\""),
				arguments("the value null", "null"), arguments("no body", ""));
	}

	/** Such a body is small, but a reader with recursion can end with an error for it. */
	@Test
	void makeGivesStatus400AndKeepsNothingWhenTheValueHas20000Levels() {
		LoggedInUser sender = logInAMember();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				"{ \"name\": \"deep\", \"value\": " + "[".repeat(20_000) + "]".repeat(20_000) + " }");

		assertThat(make).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
	}

	@Test
	void makeGivesCreatedWhenTheBodyHas64Kb() {
		LoggedInUser sender = logInAMember();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), bodyOfSize(LIMIT_BYTES));

		GlobalVariableRequests.keyOf(make);
	}

	@Test
	void makeGivesBodyTooLargeAndKeepsNothingWhenTheBodyIsOneByteLargerThan64Kb() {
		LoggedInUser sender = logInAMember();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), bodyOfSize(LIMIT_BYTES + 1));

		LoginRequests.assertProblem(make, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
	}

	@Test
	void makeGivesUnsupportedMediaTypeAndKeepsNothingWhenTheMediaTypeIsNotJson() {
		LoggedInUser sender = logInAMember();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), MediaType.TEXT_PLAIN,
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5").toString());

		LoginRequests.assertProblem(make, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
	}

	/** The other sender has no access to the global variable, and gets the same response as its owner. */
	@Test
	void makeGivesNameInUseWithoutTheOwnerAndKeepsNothingWhenTheNameIsInUseInTheTenantAlsoInOtherCase(
			CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		LoggedInUser other = logInAMember();
		String ownerName = usernameOf(owner);
		String kept = marker();
		String name = GlobalVariableRequests.aName();
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + kept + "\"").toString()));

		for (LoggedInUser sender : List.of(owner, other)) {
			for (String inUse : List.of(name, name.toUpperCase(Locale.ROOT), name.toLowerCase(Locale.ROOT))) {
				String refused = marker();
				MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
						GlobalVariableRequests.body(inUse, "\"" + refused + "\"").toString());

				LoginRequests.assertProblem(make, HttpStatus.CONFLICT, NAME_IN_USE);
				assertThat(LoginRequests.bodyOf(make)).as("the response").doesNotContain(ownerName)
					.doesNotContain(owner.userId())
					.doesNotContain(key)
					.doesNotContain(kept)
					.doesNotContain(refused);
				assertThat(output.getAll()).as("the log").doesNotContain(refused);
			}
		}
		assertThat(variablesOf(owner)).as("the global variables of the owner").isEqualTo(1);
		assertThat(variablesOf(other)).as("the global variables of the other sender").isZero();
	}

	/** The database keeps the names unique, so no check before the insert can let 2 global variables through. */
	@Test
	void makeKeepsOneVariableWhenTwoMakesWithTheSameNameRunAtTheSameTime() throws Exception {
		LoggedInUser first = logInAMember();
		LoggedInUser second = logInAMember();
		int rounds = 10;

		for (int round = 0; round < rounds; round++) {
			String name = GlobalVariableRequests.aName();
			CyclicBarrier together = new CyclicBarrier(2);
			try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
				List<Future<MvcTestResult>> makes = List.of(
						threads.submit(makeAtTheSameTime(together, first, name.toUpperCase(Locale.ROOT))),
						threads.submit(makeAtTheSameTime(together, second, name.toLowerCase(Locale.ROOT))));
				List<MvcTestResult> results = List.of(makes.getFirst().get(60, TimeUnit.SECONDS),
						makes.getLast().get(60, TimeUnit.SECONDS));

				assertThat(results).as("the status codes of the 2 makes")
					.extracting(result -> result.getResponse().getStatus())
					.containsExactlyInAnyOrder(HttpStatus.CREATED.value(), HttpStatus.CONFLICT.value());
				MvcTestResult refused = results.stream()
					.filter(result -> result.getResponse().getStatus() == HttpStatus.CONFLICT.value())
					.findFirst()
					.orElseThrow();
				LoginRequests.assertProblem(refused, HttpStatus.CONFLICT, NAME_IN_USE);
			}
		}
		assertThat(variablesOf(first) + variablesOf(second)).as("the global variables of the 2 senders")
			.isEqualTo(rounds);
	}

	/** The test moves the first global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void makeGivesCreatedWhenOnlyAVariableOfAnotherTenantHasTheName() {
		LoggedInUser sender = logInAMember();
		String name = GlobalVariableRequests.aName();
		String key = make(sender, name);
		long moved = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount();
		assertThat(moved).as("the global variables that moved to another tenant").isEqualTo(1);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString());

		assertThat(GlobalVariableRequests.keyOf(make)).isNotEqualTo(key);
	}

	/** The session JWT of the sender is still valid after the delete. */
	@Test
	void makeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderIsDeleted() {
		LoggedInUser sender = logInAMember();
		String name = GlobalVariableRequests.aName();
		MvcTestResult delete = UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				sender.userId());
		assertThat(delete).as("the delete of the sender by the default admin").hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString());

		assertThat(make).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(make).bodyText().isEmpty();
		assertThat(variablesOf(sender)).as("the global variables of the deleted sender").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { Roles.MEMBER, Roles.ADMIN })
	void makeGivesCreatedWhenTheSenderHasTheRole(String role) {
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);

		make(sender, GlobalVariableRequests.aName());

		assertThat(variablesOf(sender)).as("the global variables of the sender").isEqualTo(1);
	}

	@Test
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderHasNoRole() {
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5").toString());

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
	}

	/**
	 * An operator can set the loggers of Spring to TRACE, and Spring then writes the text of a body to the log. The text
	 * of a body of bytes is the hexadecimal or the decimal number of each byte, which depends on the version of Spring,
	 * and a person can change these numbers back into the value.
	 */
	@Test
	void makeAndReadShowNoValueInTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		String marker = marker();
		ObjectNode body = GlobalVariableRequests.body(GlobalVariableRequests.aName(),
				"{ \"text\": \"" + marker + "\", \"list\": [ \"" + marker + "\" ] }");
		logging.setLogLevel(SPRING_WEB, LogLevel.TRACE);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());
		String key = GlobalVariableRequests.keyOf(make);
		MvcTestResult read = GlobalVariableRequests.read(mvc, sender.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(LoginRequests.bodyOf(read)).as("the response of the read").contains(marker);
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		assertThat(output.getAll()).as("the log").doesNotContain(marker)
			.doesNotContainIgnoringCase(asHexadecimalNumbers(marker))
			.doesNotContain(asDecimalNumbers(marker));
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a global variable with the name and the value 5, and gives its key. */
	private String make(LoggedInUser sender, String name) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.body(name, "5").toString()));
	}

	private Callable<MvcTestResult> makeAtTheSameTime(CyclicBarrier together, LoggedInUser sender, String name) {
		return () -> {
			together.await(30, TimeUnit.SECONDS);
			return GlobalVariableRequests.make(mvc, sender.sessionJwt(),
					GlobalVariableRequests.body(name, "5").toString());
		};
	}

	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	private long variablesOf(LoggedInUser user) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.countDocuments(new Document("owner", user.userId()));
	}

	/** The document of the global variable, as the MongoDB client of the test reads it: the key is the document ID. */
	private Document storedVariable(String key) {
		Document stored = mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored global variable %s", key).isNotNull();
		return stored;
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult make) {
		return JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*]");
	}

	/** An entry of {@code errors}: the name of the field and the problem code, and no other field. */
	private static Map<String, Object> error(String field, String problem) {
		return Map.of("field", field, "problem", problem);
	}

	/** The UTF-8 bytes of the text as Spring 7 writes a body of bytes to the log, for example {@code 7b22}. */
	private static String asHexadecimalNumbers(String text) {
		return HexFormat.of().formatHex(text.getBytes(StandardCharsets.UTF_8));
	}

	/** The UTF-8 bytes of the text as Spring 6 writes a body of bytes to the log, for example {@code 123, 34}. */
	private static String asDecimalNumbers(String text) {
		StringJoiner numbers = new StringJoiner(", ");
		for (byte next : text.getBytes(StandardCharsets.UTF_8)) {
			numbers.add(String.valueOf(next));
		}
		return numbers.toString();
	}

	/** The JSON value in lists; the outer list is the first level. */
	private static JsonNode inLists(JsonNode value, int lists) {
		return GlobalVariableRequests.json("[".repeat(lists) + value + "]".repeat(lists));
	}

	/** A body of a make that keeps all rules, with a value of so many characters that the body has the size. */
	private static String bodyOfSize(int bytes) {
		int withoutTheValue = GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"\"").toString().length();
		String body = GlobalVariableRequests
			.body(GlobalVariableRequests.aName(), "\"" + "x".repeat(bytes - withoutTheValue) + "\"")
			.toString();
		assertThat(body.getBytes(StandardCharsets.UTF_8)).as("the body").hasSize(bytes);
		return body;
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

	private static Consumer<ObjectNode> change(Consumer<ObjectNode> change) {
		return change;
	}

}
