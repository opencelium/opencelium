package io.opencelium.core.variables.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.bson.types.Binary;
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
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;

/**
 * An OpenCelium user makes a secret global variable: the body has {@code secret} as {@code true}, a text as the value,
 * and 1 to 20 addresses that a request can send the secret to, each with a host of 253 characters or less. The response
 * of the make, each read and each entry of a list show {@code ****} in place of the value, for each access level, and
 * they show the addresses as {@code scheme://host:port}.
 * <p>
 * Core keeps the value as exactly 1 encrypted secret of the tenant. No document holds the value as a text, and the
 * document of the global variable names only the secret ID. No log line and no error response holds the value. A
 * refused make leaves no global variable and no secret. An error of the database at the write of the global variable
 * leaves the secret, because the database can have written the global variable that names it.
 * <p>
 * The value of a secret is a text of 1 character or more, but not {@code ****}. A secret without an address, and an
 * address without {@code secret}, get the status code 400 and the error {@code invalid-global-variable}, whose field
 * {@code errors} names each incorrect field. A global variable is not secret when the body does not say it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SecretGlobalVariableTest {

	private static final String MASK = "****";

	private static final String ADDRESS = "https://chat.example.com";

	/** The address as a response shows it. */
	private static final String SHOWN_ADDRESS = "https://chat.example.com:443";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String INVALID_FIELDS = "invalid-global-variable";

	private static final String SPRING_WEB = "org.springframework.web";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SecretGlobalVariableTest.class, () -> dataDir);
	}

	/** The secret storage of the application, which refuses the new secret in 1 test. */
	@MockitoSpyBean
	SecretProvider secrets;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private StoredGlobalVariables storage;

	@BeforeEach
	void readTheDatabaseOfTheTest() {
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	/** The log level belongs to the JVM, so it must not stay for the next test. */
	@AfterEach
	void logAsBefore() {
		logging.setLogLevel(SPRING_WEB, null);
	}

	/** An address with {@code http} is permitted too. */
	@Test
	void makeAndReadGiveTheMaskAndTheAddressesWithTheirPortWhenTheVariableIsSecret() {
		LoggedInUser owner = logInAMember();
		String name = GlobalVariableRequests.aName();
		ObjectNode body = GlobalVariableRequests.secretBody(name, marker(), ADDRESS, "HTTP://Files.Example.com:8080");
		body.put("description", "The token of the chat.");

		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = GlobalVariableRequests.keyOf(make);
		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read").hasStatusOk();
		ObjectNode expected = readForm(key, name, owner, "admin", SHOWN_ADDRESS, "http://files.example.com:8080");
		expected.put("description", "The token of the chat.");
		for (MvcTestResult response : List.of(make, read)) {
			assertThat(bodyOf(response)).isEqualTo(expected);
			assertThat(response.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
				.containsExactly(FIRST_ETAG);
		}
	}

	@Test
	void makeGivesTheAddressWhenItsHostHas253Characters() {
		LoggedInUser owner = logInAMember();
		String address = "https://" + GlobalVariableRequests.aHost(253) + ":443";
		ObjectNode body = GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), marker(), address);

		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString());

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(make).bodyJson().extractingPath("$.addresses").isEqualTo(List.of(address));
	}

	@Test
	void makeKeepsTheValueOnlyAsOneEncryptedSecretOfTheTenantWhenTheVariableIsSecret() {
		LoggedInUser owner = logInAMember();
		String value = marker();
		Set<String> secretsBefore = storage.secretIds();

		String key = makeASecret(owner, value);

		Set<String> added = newSecretIds(secretsBefore);
		assertThat(added).as("the new secrets").hasSize(1);
		String secretId = added.iterator().next();
		assertThat(storage.plaintextOf(secretId)).as("the value in the secret storage").isEqualTo(value);
		Document secret = mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION)
			.find(new Document("_id", secretId))
			.first();
		assertThat(secret).as("the stored secret").containsEntry("tenantId", "self-host-tenant");
		Document stored = storage.variable(key);
		assertThat(stored).as("the stored global variable").doesNotContainKey("value");
		assertThat(stored.toJson()).as("the stored global variable").contains("\"" + secretId + "\"");
		assertNoDocumentHolds(value);
	}

	/**
	 * Each access level has 1 OpenCelium user with an ACL entry. The tenant admin has no ACL entry, so only the list
	 * with {@code all=true} gives it the global variable.
	 */
	@Test
	void readAndListGiveTheMaskWhenAnOpenCeliumUserWithAnyAccessLevelReads() {
		LoggedInUser owner = logInAMember();
		String name = GlobalVariableRequests.aName();
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, marker(), ADDRESS).toString()));
		List<Document> entries = new ArrayList<>();
		List<Reader> readers = new ArrayList<>();
		for (String level : List.of("view", "execute", "edit", "delete", "admin")) {
			LoggedInUser user = logInAMember();
			entries.add(new Document("kind", "user").append("userId", user.userId()).append("level", level));
			readers.add(new Reader(user.sessionJwt(), level));
		}
		readers.add(new Reader(owner.sessionJwt(), "admin"));
		setInTheDocument(key, "acl", entries);

		for (Reader reader : readers) {
			ObjectNode expected = readForm(key, name, owner, reader.access(), SHOWN_ADDRESS);
			MvcTestResult read = GlobalVariableRequests.read(mvc, reader.sessionJwt(), key);
			assertThat(read).as("the read with the access level %s", reader.access()).hasStatusOk();
			assertThat(bodyOf(read)).isEqualTo(expected);
			assertThat(entryOf(GlobalVariableRequests.list(mvc, reader.sessionJwt()), key)).isEqualTo(expected);
		}
		String adminJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		ObjectNode ofTheAdmin = readForm(key, name, owner, "admin", SHOWN_ADDRESS);
		assertThat(bodyOf(GlobalVariableRequests.read(mvc, adminJwt, key))).as("the read of the tenant admin")
			.isEqualTo(ofTheAdmin);
		assertThat(entryOf(GlobalVariableRequests.listAll(mvc, adminJwt), key)).as("the entry of the tenant admin")
			.isEqualTo(ofTheAdmin);
	}

	/** A list leaves out a value larger than 1,024 bytes, but the value of a secret is always the mask there. */
	@Test
	void listGivesTheMaskWhenTheSecretIsLargerThanTheLargestValueOfAList() {
		LoggedInUser owner = logInAMember();
		String key = makeASecret(owner, "x".repeat(2_048));

		JsonNode entry = entryOf(GlobalVariableRequests.list(mvc, owner.sessionJwt()), key);

		assertThat(entry.get("value")).as("the value of the entry")
			.isEqualTo(GlobalVariableRequests.json("\"" + MASK + "\""));
	}

	/**
	 * An operator can set the loggers of Spring to TRACE, and Spring then writes the text of a body to the log. The
	 * text of a body of bytes is the hexadecimal or the decimal number of each byte, which depends on the version of
	 * Spring.
	 * The second make has a name in use, so core writes its secret and then refuses the global variable.
	 */
	@Test
	void makeReadAndListShowNoSecretInTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		String name = GlobalVariableRequests.aName();
		String kept = marker();
		String refused = marker();
		logging.setLogLevel(SPRING_WEB, LogLevel.TRACE);

		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, kept, ADDRESS).toString()));
		MvcTestResult second = GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, refused, ADDRESS).toString());
		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult list = GlobalVariableRequests.list(mvc, owner.sessionJwt());

		assertThat(second).as("the make with a name in use").hasStatus(HttpStatus.CONFLICT);
		assertThat(read).as("the read").hasStatusOk();
		assertThat(list).as("the list").hasStatusOk();
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		for (String value : List.of(kept, refused)) {
			assertThat(output.getAll()).as("the log").doesNotContain(value)
				.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(value))
				.doesNotContain(Bytes.asDecimalNumbers(value));
		}
	}

	/**
	 * The text {@code ****} is a correct value of a global variable that is not secret. {@code null} gives the default
	 * of a field: {@code false} for {@code secret}, and no address.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"secret\": false }", "{ \"secret\": null }", "{ \"addresses\": null }",
			"{ \"secret\": false, \"addresses\": null }" })
	void makeKeepsTheValueInTheVariableAndNoSecretWhenTheVariableIsNotSecret(String otherFields) {
		LoggedInUser owner = logInAMember();
		ObjectNode body = GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"" + MASK + "\"");
		body.setAll((ObjectNode) GlobalVariableRequests.json(otherFields));
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = GlobalVariableRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.secret").isEqualTo(false);
		assertThat(make).bodyJson().extractingPath("$.addresses").isNull();
		assertThat(GlobalVariableRequests.valueOf(make)).as("the value")
			.isEqualTo(GlobalVariableRequests.json("\"" + MASK + "\""));
		assertThat(storage.variable(key)).as("the stored global variable").containsEntry("value", MASK);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/** Each body breaks 1 rule of a secret global variable, so the response has 1 error only. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("secretsThatBreakARule")
	void makeNamesTheFieldAndKeepsNothingWhenASecretBreaksARule(String form, String field, String problem,
			String template, CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		String marker = marker();
		Set<String> secretsBefore = storage.secretIds();
		String body = template.replace("NAME", GlobalVariableRequests.aName()).replace("MARKER", marker);

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body);

		assertRefusedOnlyFor(make, field, problem);
		assertNothingIsKept(sender, secretsBefore);
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	static Stream<Arguments> secretsThatBreakARule() {
		return Stream.of(
				arguments("no addresses", "addresses", "missing-field",
						"{ \"name\": \"NAME\", \"value\": \"MARKER\", \"secret\": true }"),
				arguments("addresses that are null", "addresses", "missing-field",
						withTheAddresses("null")),
				arguments("no address in the list", "addresses", "outside-limits", withTheAddresses("[]")),
				arguments("21 addresses", "addresses", "outside-limits",
						withTheAddresses(IntStream.rangeClosed(1, 21)
							.mapToObj(number -> "\"https://chat-" + number + ".example.com\"")
							.collect(Collectors.joining(", ", "[ ", " ]")))),
				arguments("a host of 254 characters", "addresses", "outside-limits",
						withTheAddresses("[ \"https://" + GlobalVariableRequests.aHost(254) + "\" ]")),
				arguments("addresses that are a text", "addresses", "wrong-type",
						withTheAddresses("\"https://chat.example.com\"")),
				arguments("a second address with the scheme ftp", "addresses", "wrong-form",
						withTheAddresses("[ \"https://chat.example.com\", \"ftp://files.example.com\" ]")),
				arguments("an address with a path", "addresses", "wrong-form",
						withTheAddresses("[ \"https://chat.example.com/hooks\" ]")),
				arguments("no value", "value", "missing-field",
						"{ \"name\": \"NAME\", \"secret\": true, \"addresses\": [ \"https://chat.example.com\" ] }"),
				arguments("the value null", "value", "wrong-type", withTheValue("null")),
				arguments("a number as the value", "value", "wrong-type", withTheValue("42")),
				arguments("an object as the value", "value", "wrong-type", withTheValue("{ \"token\": \"MARKER\" }")),
				arguments("a list as the value", "value", "wrong-type", withTheValue("[ \"MARKER\" ]")),
				arguments("an empty text as the value", "value", "outside-limits", withTheValue("\"\"")),
				arguments("the mask as the value", "value", "mask-value", withTheValue("\"****\"")),
				arguments("half of a surrogate pair in the value", "value", "wrong-form",
						withTheValue("\"MARKER\\ud83d\"")));
	}

	private static String withTheAddresses(String addressesJson) {
		return "{ \"name\": \"NAME\", \"value\": \"MARKER\", \"secret\": true, \"addresses\": " + addressesJson + " }";
	}

	private static String withTheValue(String valueJson) {
		return "{ \"name\": \"NAME\", \"value\": " + valueJson
				+ ", \"secret\": true, \"addresses\": [ \"https://chat.example.com\" ] }";
	}

	@Test
	void makeNamesTheValueAndTheAddressesWhenASecretHasNeitherOfThem() {
		LoggedInUser sender = logInAMember();
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\", \"secret\": true }");

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(make)).as("the errors")
			.containsExactlyInAnyOrder(Map.of("field", "value", "problem", "missing-field"),
					Map.of("field", "addresses", "problem", "missing-field"));
		assertNothingIsKept(sender, secretsBefore);
	}

	/** Core cannot know then if the value is a secret, so the response can also name another field. */
	@ParameterizedTest(name = "secret as {0}")
	@ValueSource(strings = { "\"true\"", "1", "[ true ]" })
	void makeNamesTheFieldSecretAndKeepsNothingWhenItIsNoBoolean(String secretJson, CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		String value = marker();
		ObjectNode body = GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), value, ADDRESS);
		body.set("secret", GlobalVariableRequests.json(secretJson));
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(make)).as("the errors").contains(Map.of("field", "secret", "problem", "wrong-type"));
		assertNothingIsKept(sender, secretsBefore);
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	/** The body with {@code secret} as {@code true} is correct, so only the field {@code secret} differs. */
	@Test
	void makeNamesTheAddressesAndKeepsNothingWhenTheVariableIsNotSecret() {
		LoggedInUser owner = logInAMember();
		LoggedInUser sender = logInAMember();
		makeASecret(owner, "Support");
		Set<String> secretsBefore = storage.secretIds();
		ObjectNode asFalse = GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), "Support", ADDRESS);
		asFalse.put("secret", false);
		ObjectNode missing = asFalse.deepCopy();
		missing.remove("secret");

		for (ObjectNode body : List.of(asFalse, missing)) {
			MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());

			assertRefusedOnlyFor(make, "addresses", "not-permitted");
			assertNothingIsKept(sender, secretsBefore);
		}
	}

	/** Core keeps the secret before the global variable, and only the write of the global variable finds the name. */
	@Test
	void makeGivesNameInUseAndLeavesNoSecretWhenAnotherVariableHasTheName() {
		LoggedInUser owner = logInAMember();
		LoggedInUser sender = logInAMember();
		String name = GlobalVariableRequests.aName();
		String value = marker();
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, value, ADDRESS).toString()));
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.secretBody(name, marker(), ADDRESS).toString());

		LoginRequests.assertProblem(make, HttpStatus.CONFLICT, "global-variable-name-in-use");
		assertNothingIsKept(sender, secretsBefore);
		assertThat(storage.plaintextOf(storage.secretIdOf(key))).as("the secret of the first global variable")
			.isEqualTo(value);
	}

	/** The database refuses the description of the test with a rule of the collection. */
	@Test
	void makeGivesMakeFailedAndKeepsTheSecretWhenTheWriteOfTheVariableStopsWithAnError(CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		makeASecret(sender, marker());
		long variablesBefore = variablesOf(sender);
		Set<String> secretsBefore = storage.secretIds();
		String value = marker();
		ObjectNode body = GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), value, ADDRESS);
		body.put("description", "refused");

		MvcTestResult make;
		storage.setRuleOfTheCollection(new Document("description", new Document("$ne", "refused")));
		try {
			make = GlobalVariableRequests.make(mvc, sender.sessionJwt(), body.toString());
		}
		finally {
			storage.setRuleOfTheCollection(new Document());
		}

		LoginRequests.assertProblem(make, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		assertThat(variablesOf(sender)).as("the global variables of the sender").isEqualTo(variablesBefore);
		assertThat(storage.secretIds()).as("the secrets of the tenant")
			.containsAll(secretsBefore)
			.hasSize(secretsBefore.size() + 1);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	@Test
	void makeGivesMakeFailedAndKeepsNoVariableWhenTheSecretStorageRefusesTheSecret(CapturedOutput output) {
		LoggedInUser sender = logInAMember();
		String value = marker();
		Set<String> secretsBefore = storage.secretIds();
		willThrow(new DataAccessResourceFailureException("The secret storage does not answer.")).given(secrets)
			.store(any(), any());

		MvcTestResult make = GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), value, ADDRESS).toString());

		LoginRequests.assertProblem(make, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		assertNothingIsKept(sender, secretsBefore);
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	/** The response has the status code 400 and 1 error, with the field and its problem code. */
	private static void assertRefusedOnlyFor(MvcTestResult make, String field, String problem) {
		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(make)).as("the errors").containsExactly(Map.of("field", field, "problem", problem));
	}

	private void assertNothingIsKept(LoggedInUser sender, Set<String> secretsBefore) {
		assertThat(variablesOf(sender)).as("the global variables of the sender").isZero();
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/** No document of the database holds the text, also not in a list, in an object in it or as bytes. */
	private void assertNoDocumentHolds(String text) {
		for (String collection : mongo.getCollectionNames()) {
			mongo.getCollection(collection).find().forEach(document -> assertDoesNotHold(document, text, collection));
		}
	}

	private static void assertDoesNotHold(Object value, String text, String place) {
		switch (value) {
			case Document document -> document
				.forEach((field, inner) -> assertDoesNotHold(inner, text, place + "." + field));
			case List<?> list -> list.forEach(inner -> assertDoesNotHold(inner, text, place));
			case Binary binary -> assertThat(
					Bytes.contains(binary.getData(), text.getBytes(StandardCharsets.UTF_8))).as(place).isFalse();
			case null -> {
			}
			default -> assertThat(value.toString()).as(place).doesNotContain(text);
		}
	}

	/** The read form of a secret global variable without a description, for a reader with the access level. */
	private ObjectNode readForm(String key, String name, LoggedInUser owner, String access, String... addresses) {
		ObjectNode form = GlobalVariableRequests.body(name, "\"" + MASK + "\"");
		form.put("key", key);
		form.putNull("description");
		form.putNull("workflows");
		form.put("secret", true);
		ArrayNode list = form.putArray("addresses");
		for (String address : addresses) {
			list.add(address);
		}
		form.put("owner", LoginRequests.usernameOf(mongo, owner));
		form.put("access", access);
		return form;
	}

	private static JsonNode bodyOf(MvcTestResult response) {
		return GlobalVariableRequests.json(LoginRequests.bodyOf(response));
	}

	/** The only entry of the list for the global variable. */
	private static JsonNode entryOf(MvcTestResult list, String key) {
		assertThat(list).as("the list").hasStatusOk();
		List<JsonNode> entries = new ArrayList<>();
		bodyOf(list).forEach(entry -> {
			if (key.equals(entry.get("key").stringValue())) {
				entries.add(entry);
			}
		});
		assertThat(entries).as("the entries of the global variable %s", key).hasSize(1);
		return entries.getFirst();
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a secret global variable with the value and 1 address, and gives its key. */
	private String makeASecret(LoggedInUser owner, String value) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), value, ADDRESS).toString()));
	}

	private long variablesOf(LoggedInUser user) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.countDocuments(new Document("owner", user.userId()));
	}

	/** Sets a field in the document of the global variable, for a state that no request of the tests gives. */
	private void setInTheDocument(String key, String field, Object value) {
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the changed documents").isEqualTo(1);
	}

	private Set<String> newSecretIds(Set<String> before) {
		Set<String> added = storage.secretIds();
		added.removeAll(before);
		return added;
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult make) {
		return JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*]");
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

	/**
	 * An OpenCelium user who reads the global variable.
	 *
	 * @param sessionJwt the session JWT of its login
	 * @param access     its access level on the global variable, in lower case
	 */
	private record Reader(String sessionJwt, String access) {

		@Override
		public String toString() {
			return "Reader[access=" + access + "]";
		}

	}

}
