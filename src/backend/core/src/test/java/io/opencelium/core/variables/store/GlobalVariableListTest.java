package io.opencelium.core.variables.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.setup.steps.SetupContext;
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
 * An OpenCelium user lists its global variables with {@code GET /api/global-variables}. The response has the status
 * code 200 and a JSON array without pages, in the order of the names, not case-sensitive. An entry has exactly the
 * fields of the read of a global variable: the key, the name, the value, the description or {@code null},
 * {@code workflows} as {@code null} for a global variable without a workflow limit, {@code secret} as {@code false} and
 * {@code addresses} as {@code null} for a global variable that is not secret, the username of the owner in
 * {@code owner}, and the access level of the OpenCelium user who lists in {@code access}, which is {@code admin} for
 * the owner. A session JWT is sufficient, also without a role.
 * <p>
 * An entry has no field {@code value} when the value is larger than 1 KB, which is 1,024 bytes. The size of a value is
 * the number of UTF-8 bytes of its JSON text as the response gives it, with the quotes of a text and without spaces
 * between the parts. A value of exactly 1,024 bytes and a value that is {@code null} stay in the entry.
 * <p>
 * With {@code all=true}, the tenant admin gets each global variable of the tenant with {@code admin} in {@code access},
 * and another OpenCelium user gets the status code 403. Without it, the tenant admin gets only its own global
 * variables. No list holds a global variable of another tenant, and no log line holds a value of the list. The default
 * admin of the setup is the tenant admin; the other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GlobalVariableListTest {

	private static final String SPRING_WEB = "org.springframework.web";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableListTest.class, () -> dataDir);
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

	/**
	 * Each test starts without a global variable: the list with {@code all=true} gives each one of the tenant, and the
	 * default admin is the same OpenCelium user in each test.
	 */
	@BeforeEach
	void removeEachVariable() {
		mongo.getCollection(GlobalVariableRequests.COLLECTION).deleteMany(new Document());
	}

	/** The log level belongs to the JVM, so it must not stay for the next test. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(SPRING_WEB, null);
	}

	@Test
	void listGivesOnlyTheOwnVariablesWithEachFieldOfTheReadAndAdminInAccessWhenAnotherUserHasAVariable() {
		Owner owner = anOwner();
		Owner other = anOwner();
		ObjectNode team = make(owner, "defaultTeam", "\"Support\"", "The team of a new ticket.");
		ObjectNode limit = make(owner, "limit", "5", null);
		ObjectNode ofTheOther = make(other, "chatBaseUrl", "\"https://chat.example.com\"", null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheOther = GlobalVariableRequests.list(mvc, other.sessionJwt());

		assertEntries("the list of the owner", list, team, limit);
		assertEntries("the list of the other user", listOfTheOther, ofTheOther);
	}

	/**
	 * The makes are in the order {@code beta}, {@code Alpha}, {@code Gamma}, {@code delta}. A case-sensitive order puts
	 * {@code Alpha} and {@code Gamma} before {@code beta}.
	 */
	@Test
	void listOrdersTheVariablesByNameNotCaseSensitiveWhenTheNamesDifferInCase() {
		Owner owner = anOwner();
		ObjectNode beta = make(owner, "beta", "1", null);
		ObjectNode alpha = make(owner, "Alpha", "2", null);
		ObjectNode gamma = make(owner, "Gamma", "3", null);
		ObjectNode delta = make(owner, "delta", "4", null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, alpha, beta, delta, gamma);
	}

	/** The keys of the object have a meaning for the database or for its client. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "\"\"", "false", "1.50", "[ \"a\", null, { \"b\": [ 1, 2 ] } ]",
			"{ \"a.b\": 1, \"$set\": { \"$unset\": 2 }, \"_class\": \"java.lang.String\", \"_id\": 3 }" })
	void listGivesTheValueOfTheMakeWhenTheValueIsAJsonValue(String value) {
		Owner owner = anOwner();
		ObjectNode entry = make(owner, "limit", value, null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, entry);
	}

	/** The size of each value is 1,024 bytes, the largest size of a value in a list. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOf1024Bytes")
	void listGivesTheValueWhenItsSizeIs1024Bytes(String form, String value) {
		assertThat(value.getBytes(StandardCharsets.UTF_8)).as("the JSON text of the value").hasSize(1_024);
		Owner owner = anOwner();
		ObjectNode entry = make(owner, "limit", value, null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, entry);
	}

	/** Each JSON text has no space between its parts. The quotes of a text are 2 bytes. */
	static Stream<Arguments> valuesOf1024Bytes() {
		return Stream.of(arguments("a text of 1,022 characters", "\"" + "x".repeat(1_022) + "\""),
				arguments("a text of 511 characters with 2 bytes each", "\"" + "\u00e9".repeat(511) + "\""),
				arguments("a list of 511 numbers", "[10" + ",1".repeat(510) + "]"));
	}

	/**
	 * The request has a space before each number but the first, so the value has 1,534 bytes in the request and 1,024
	 * bytes in the response. Only the size in the response counts.
	 */
	@Test
	void listGivesTheValueWhenItsSizeIs1024BytesOnlyWithoutTheSpacesOfTheRequest() {
		String sent = "[10" + ", 1".repeat(510) + "]";
		String withoutSpaces = "[10" + ",1".repeat(510) + "]";
		assertThat(sent.getBytes(StandardCharsets.UTF_8)).as("the value in the request").hasSize(1_534);
		assertThat(withoutSpaces.getBytes(StandardCharsets.UTF_8)).as("the value without spaces").hasSize(1_024);
		Owner owner = anOwner();
		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				"{\"name\": \"limit\", \"value\": " + sent + "}");
		ObjectNode entry = entryOf(make, owner, "limit", withoutSpaces, null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, entry);
	}

	/**
	 * The size of each value is 1,025 bytes, 1 byte more than the largest size of a value in a list. The other global
	 * variable has the value {@code null}, so its entry shows the difference between a value that is {@code null} and a
	 * value that the list leaves out.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOf1025Bytes")
	void listLeavesOutTheFieldValueOfTheVariableWhenItsSizeIs1025Bytes(String form, String value) {
		assertThat(value.getBytes(StandardCharsets.UTF_8)).as("the JSON text of the value").hasSize(1_025);
		Owner owner = anOwner();
		ObjectNode large = make(owner, "large", value, "A large value.");
		ObjectNode small = make(owner, "small", "null", null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());

		assertEntries("the list", list, withoutTheValue(large), small);
	}

	/**
	 * Each JSON text has no space between its parts. The text with 2 bytes for almost each character has only 512
	 * characters, and the text with a line break has 1,022 characters, because its JSON text has 2 bytes for the line
	 * break.
	 */
	static Stream<Arguments> valuesOf1025Bytes() {
		return Stream.of(arguments("a text of 1,023 characters", "\"" + "x".repeat(1_023) + "\""),
				arguments("a text of 511 characters with 2 bytes each and 1 with 1 byte",
						"\"" + "\u00e9".repeat(511) + "x\""),
				arguments("a text of 1,021 characters and a line break", "\"" + "x".repeat(1_021) + "\\n\""),
				arguments("a list of 512 numbers", "[1" + ",1".repeat(511) + "]"),
				arguments("an object with a key of 1,019 characters", "{\"" + "k".repeat(1_019) + "\":1}"));
	}

	@Test
	void listGivesAnEmptyArrayWhenOnlyAnotherUserHasAVariable() {
		Owner user = anOwner();
		make(anOwner(), "limit", "5", null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, user.sessionJwt());

		assertEntries("the list", list);
	}

	@Test
	void listGivesOnlyTheOwnVariablesWhenTheTenantAdminListsWithoutAllTrue() {
		Owner admin = theTenantAdmin();
		ObjectNode own = make(admin, "limit", "5", null);
		make(anOwner(), "defaultTeam", "\"Support\"", null);

		MvcTestResult list = GlobalVariableRequests.list(mvc, admin.sessionJwt());

		assertEntries("the list of the tenant admin", list, own);
	}

	/** The order of the makes is not the order of the names, and the names of 1 owner are not next to each other. */
	@Test
	void listWithAllTrueGivesEachVariableOfTheTenantWithItsOwnerAndAdminInAccessWhenTheTenantAdminLists() {
		Owner admin = theTenantAdmin();
		Owner owner = anOwner();
		Owner otherOwner = anOwner();
		ObjectNode delta = make(owner, "delta", "\"" + "x".repeat(2_048) + "\"", "A large value.");
		ObjectNode beta = make(admin, "beta", "5", null);
		ObjectNode gamma = make(otherOwner, "gamma", "null", null);
		ObjectNode alpha = make(owner, "alpha", "\"Support\"", "The team of a new ticket.");

		MvcTestResult list = GlobalVariableRequests.listAll(mvc, admin.sessionJwt());

		assertEntries("the list of the tenant admin with all=true", list, alpha, beta, withoutTheValue(delta), gamma);
	}

	/** The OpenCelium user has an own global variable, thus the access level {@code admin} on it. */
	@Test
	void listWithAllTrueGivesAccessDeniedWhenTheUserIsNotTheTenantAdmin() {
		Owner user = anOwner();
		make(user, "limit", "5", null);

		MvcTestResult list = GlobalVariableRequests.listAll(mvc, user.sessionJwt());

		LoginRequests.assertProblem(list, HttpStatus.FORBIDDEN, "access-denied");
	}

	/** The test moves the global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void listGivesNoVariableOfAnotherTenantWhenTheOwnerOrTheTenantAdminLists() {
		Owner owner = anOwner();
		ObjectNode kept = make(owner, "limit", "5", null);
		ObjectNode moved = make(owner, "defaultTeam", "\"Support\"", null);
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", moved.get("key").stringValue()),
					new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount();
		assertThat(changed).as("the global variables that moved to another tenant").isEqualTo(1);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheAdmin = GlobalVariableRequests.listAll(mvc, theTenantAdmin().sessionJwt());

		assertEntries("the list of the owner", list, kept);
		assertEntries("the list of the tenant admin with all=true", listOfTheAdmin, kept);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void listNeedsASessionJwtAndNoRoleWhenTheOwnerLists() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode entry = make(ownerOf(user), "limit", "5", null);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, user.userId(), Set.of());

		MvcTestResult list = GlobalVariableRequests.list(mvc, withoutARole);
		MvcTestResult withoutASession = mvc.get().uri(GlobalVariableRequests.PATH).exchange();

		assertEntries("the list without a role", list, entry);
		assertThat(withoutASession).as("the list without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
	}

	/** An operator can set the loggers of Spring to TRACE, and Spring then writes the text of a response to the log. */
	@Test
	void listShowsNoValueInTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		Owner owner = anOwner();
		String adminJwt = theTenantAdmin().sessionJwt();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		make(owner, "limit", "{ \"text\": \"" + marker + "\", \"list\": [ \"" + marker + "\" ] }", null);
		logging.setLogLevel(SPRING_WEB, LogLevel.TRACE);

		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheAdmin = GlobalVariableRequests.listAll(mvc, adminJwt);

		for (MvcTestResult response : List.of(list, listOfTheAdmin)) {
			assertThat(response).as("the list").hasStatusOk();
			assertThat(LoginRequests.bodyOf(response)).as("the response of the list").contains(marker);
		}
		assertThat(output.getAll().lines()).as("the TRACE log lines of the writer of the response body")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("RequestResponseBodyMethodProcessor"));
		assertThat(output.getAll()).as("the log").doesNotContain(marker)
			.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(marker))
			.doesNotContain(Bytes.asDecimalNumbers(marker));
	}

	/**
	 * Asserts that the list has the status code 200, the media type {@code application/json} and exactly the entries in
	 * their order, each with exactly its fields. The comparison keeps each digit of a number.
	 */
	private static void assertEntries(String description, MvcTestResult list, ObjectNode... entries) {
		assertThat(list).as(description).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		ArrayNode expected = JsonNodeFactory.instance.arrayNode();
		expected.addAll(List.of(entries));
		assertThat(GlobalVariableRequests.json(LoginRequests.bodyOf(list))).as(description).isEqualTo(expected);
	}

	/**
	 * Makes a global variable, which must succeed, and gives the entry of it that a list must show to its owner and to
	 * the tenant admin.
	 *
	 * @param valueJson   the JSON text of the value
	 * @param description the description; {@code null} for a body without the field
	 */
	private ObjectNode make(Owner owner, String name, String valueJson, String description) {
		ObjectNode body = GlobalVariableRequests.body(name, valueJson);
		if (description != null) {
			body.put("description", description);
		}
		return entryOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString()), owner, name, valueJson,
				description);
	}

	/** The entry of the global variable of the make, which must be successful, for its owner and the tenant admin. */
	private static ObjectNode entryOf(MvcTestResult make, Owner owner, String name, String valueJson,
			String description) {
		ObjectNode entry = GlobalVariableRequests.body(name, valueJson);
		entry.put("key", GlobalVariableRequests.keyOf(make));
		entry.put("description", description);
		entry.putNull("workflows");
		entry.put("secret", false);
		entry.putNull("addresses");
		entry.put("owner", owner.username());
		entry.put("access", "admin");
		return entry;
	}

	/** The entry without the field {@code value}. */
	private static ObjectNode withoutTheValue(ObjectNode entry) {
		ObjectNode result = entry.deepCopy();
		result.remove("value");
		return result;
	}

	/** A new OpenCelium user with the role {@code MEMBER}, logged in, with the username that the database holds. */
	private Owner anOwner() {
		return ownerOf(LoginRequests.logInANewUser(mvc, tenantRunner, documents));
	}

	private Owner ownerOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return new Owner(user.sessionJwt(), stored.username());
	}

	/** The default admin of the setup, logged in. */
	private Owner theTenantAdmin() {
		return new Owner(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), SetupContext.DEFAULT_ADMIN_USERNAME);
	}

	/**
	 * An OpenCelium user who makes global variables.
	 *
	 * @param sessionJwt the session JWT of its login
	 * @param username   its username
	 */
	private record Owner(String sessionJwt, String username) {

		@Override
		public String toString() {
			return "Owner[username=" + username + "]";
		}

	}

}
