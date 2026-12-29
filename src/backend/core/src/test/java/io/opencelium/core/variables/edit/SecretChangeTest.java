package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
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
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

/**
 * An OpenCelium user changes or deletes a secret global variable. The response of a change shows {@code ****} in place
 * of the value. A change without {@code value} keeps the secret, but 2 changes must also give {@code value}: a new
 * address in {@code addresses}, and {@code secret} from {@code true} to {@code false}. Without it, they get the status
 * code 400 and the error {@code invalid-global-variable}, which names {@code value}. This applies to each sender, also
 * to the owner. An address in another form, for example with the default port, is no new address.
 * <p>
 * A change examines only the addresses of its body. So a stored address whose host has more characters than the limit
 * stays, and does not refuse a change of another field. The same address in the body gets the status code 400.
 * <p>
 * A new value is a new secret of the tenant, and core deletes the replaced one. A global variable that is not secret
 * any more has no address and no secret, and its value is in its document. A global variable that becomes secret needs
 * a value and an address, so core never moves the value of before into the secret storage.
 * <p>
 * A change that core refuses, and a change whose new secret does not store, change nothing: the global variable names
 * the same secret, the secret storage has the same secrets, and the secret has the same value. This also applies when
 * another request changes or deletes the global variable, or lowers the access level, while the body arrives. A delete
 * removes the secret too. An error of the database at the update leaves the new secret, because the database can have
 * applied the update.
 * <p>
 * Core deletes a secret only when no global variable names it. A secret delete that fails leaves the change or the
 * delete complete, and core writes 1 warning with the global variable key. No log line and no error response holds a
 * value.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class SecretChangeTest {

	private static final String MASK = "****";

	private static final String ADDRESS = "https://chat.example.com";

	/** The address as a response shows it. */
	private static final String SHOWN_ADDRESS = "https://chat.example.com:443";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String INVALID_FIELDS = "invalid-global-variable";

	private static final String NOT_FOUND = "global-variable-not-found";

	private static final String SPRING_WEB = "org.springframework.web";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SecretChangeTest.class, () -> dataDir);
	}

	/** The secret storage of the application, which records each secret delete and fails the calls of a test. */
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

	@Autowired
	StepBeforeTheBody lateBody;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	/** Each secret ID that a global variable still named when core deleted the secret. */
	private final List<String> namedAtTheirDelete = new ArrayList<>();

	/** The secret IDs whose delete fails. */
	private final Set<String> failingDeletes = new HashSet<>();

	private StoredGlobalVariables storage;

	@BeforeEach
	void recordEachSecretDelete() {
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		willAnswer(call -> {
			SecretReference reference = call.getArgument(0);
			mongo.getCollection(GlobalVariableRequests.COLLECTION).find().forEach(variable -> {
				if (StoredGlobalVariables.names(variable, reference.id())) {
					namedAtTheirDelete.add(reference.id());
				}
			});
			if (failingDeletes.contains(reference.id())) {
				throw new DataAccessResourceFailureException("The secret storage does not answer.");
			}
			return call.callRealMethod();
		}).given(secrets).delete(any());
	}

	/** The log level belongs to the JVM, and a step that did not run waits for the next body. */
	@AfterEach
	void logAndBodyAsBefore() {
		logging.setLogLevel(SPRING_WEB, null);
		lateBody.clear();
	}

	@Test
	void changeReplacesTheSecretAndGivesTheMaskWhenTheBodyHasANewValue(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();
		String newValue = marker();

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + newValue + "\" }");

		assertShowsASecret(change, owner, variable.key(), SHOWN_ADDRESS);
		assertSecretIsReplaced(variable, newValue, secretsBefore);
		assertThat(LoginRequests.bodyOf(change)).as("the response").doesNotContain(newValue, variable.value());
		assertThat(output.getAll()).as("the log").doesNotContain(newValue, variable.value());
	}

	/** The last 3 bodies have the stored address in another form, and the last body has it 2 times. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"name\": \"NAME\" }", "{ \"description\": \"The token of the chat.\" }",
			"{ \"secret\": true }", "{ \"addresses\": [ \"https://chat.example.com\" ] }",
			"{ \"addresses\": [ \"https://chat.example.com:443\" ] }",
			"{ \"addresses\": [ \"HTTPS://Chat.Example.com\" ] }",
			"{ \"addresses\": [ \"https://chat.example.com:443\", \"https://chat.example.com\" ] }" })
	void changeKeepsTheSecretWhenTheBodyHasNoValueAndNoNewAddress(String template) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = change(owner, variable, template.replace("NAME", GlobalVariableRequests.aName()));

		assertShowsASecret(change, owner, variable.key(), SHOWN_ADDRESS);
		assertSecretIsKept(variable, secretsBefore);
	}

	@Test
	void changeRemovesAnAddressAndKeepsTheSecretWhenTheBodyHasNoValue() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS, "https://files.example.com");
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = change(owner, variable, "{ \"addresses\": [ \"https://files.example.com\" ] }");

		assertShowsASecret(change, owner, variable.key(), "https://files.example.com:443");
		assertSecretIsKept(variable, secretsBefore);
	}

	/** The scheme and the port are parts of the address, so another scheme or another port is a new address. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("newAddresses")
	void changeNamesTheValueAndKeepsNothingWhenTheOwnerGivesANewAddressWithoutTheValue(String form,
			String addressesJson) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);

		MvcTestResult change = change(owner, variable, "{ \"addresses\": " + addressesJson + " }");

		assertRefusedOnlyFor(change, "value", "missing-field");
		assertUnchanged(variable, before);
	}

	static Stream<Arguments> newAddresses() {
		return Stream.of(
				arguments("a second address", "[ \"https://chat.example.com\", \"https://files.example.com\" ]"),
				arguments("another host", "[ \"https://files.example.com\" ]"),
				arguments("another port", "[ \"https://chat.example.com:8443\" ]"),
				arguments("another scheme", "[ \"http://chat.example.com\" ]"),
				arguments("another scheme on the same port", "[ \"http://chat.example.com:443\" ]"));
	}

	/** The access level {@code edit} is sufficient for the change, so only the missing value refuses it. */
	@Test
	void changeNeedsTheValueForANewAddressWhenTheSenderIsTheTenantAdminOrHasAnAclEntryOfEdit() {
		LoggedInUser editor = logInAMember();

		for (String sessionJwt : List.of(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), editor.sessionJwt())) {
			LoggedInUser owner = logInAMember();
			SecretVariable variable = makeASecret(owner, ADDRESS);
			setInTheDocument(variable.key(), "acl", List.of(entry(editor, "edit")));
			Snapshot before = snapshotOf(variable);
			String newValue = marker();

			MvcTestResult withoutTheValue = GlobalVariableRequests.change(mvc, sessionJwt, variable.key(), FIRST_ETAG,
					"{ \"addresses\": [ \"https://files.example.com\" ] }");

			assertRefusedOnlyFor(withoutTheValue, "value", "missing-field");
			assertUnchanged(variable, before);

			MvcTestResult withTheValue = GlobalVariableRequests.change(mvc, sessionJwt, variable.key(), FIRST_ETAG,
					"{ \"addresses\": [ \"https://files.example.com\" ], \"value\": \"" + newValue + "\" }");

			assertShowsASecret(withTheValue, owner, variable.key(), "https://files.example.com:443");
			assertSecretIsReplaced(variable, newValue, before.secretIds());
		}
	}

	@Test
	void changeGivesTheNewAddressAndReplacesTheSecretWhenTheBodyHasTheAddressAndTheValue() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();
		String newValue = marker();

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + newValue
				+ "\", \"addresses\": [ \"https://chat.example.com\", \"http://files.example.com\" ] }");

		assertShowsASecret(change, owner, variable.key(), SHOWN_ADDRESS, "http://files.example.com:80");
		assertSecretIsReplaced(variable, newValue, secretsBefore);
	}

	@Test
	void changeGivesTheNewAddressWhenItsHostHas253Characters() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		String address = "https://" + GlobalVariableRequests.aHost(253) + ":443";

		MvcTestResult change = change(owner, variable,
				"{ \"value\": \"" + marker() + "\", \"addresses\": [ \"" + address + "\" ] }");

		assertShowsASecret(change, owner, variable.key(), address);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"name\": \"NAME\" }", "{ \"description\": \"The token of the chat.\" }",
			"{ \"secret\": true }" })
	void changeKeepsAStoredAddressAboveTheLimitWhenTheBodyHasNoAddresses(String template) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		String longAddress = storeALongAddress(variable);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = change(owner, variable, template.replace("NAME", GlobalVariableRequests.aName()));

		assertShowsASecret(change, owner, variable.key(), longAddress);
		assertSecretIsKept(variable, secretsBefore);
	}

	@Test
	void changeReplacesTheSecretAndKeepsAStoredAddressAboveTheLimitWhenTheBodyHasOnlyTheValue() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		String longAddress = storeALongAddress(variable);
		Set<String> secretsBefore = storage.secretIds();
		String newValue = marker();

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + newValue + "\" }");

		assertShowsASecret(change, owner, variable.key(), longAddress);
		assertSecretIsReplaced(variable, newValue, secretsBefore);
	}

	@Test
	void changeNamesTheAddressesAndKeepsNothingWhenTheBodyHasAStoredAddressAboveTheLimit() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		String longAddress = storeALongAddress(variable);
		Snapshot before = snapshotOf(variable);

		MvcTestResult change = change(owner, variable, "{ \"addresses\": [ \"" + longAddress + "\" ] }");

		assertRefusedOnlyFor(change, "addresses", "outside-limits");
		assertUnchanged(variable, before);
	}

	/** {@code null} gives the default of a field, and the default of {@code secret} is {@code false}. */
	@ParameterizedTest(name = "secret as {0}")
	@ValueSource(strings = { "false", "null" })
	void changeNamesTheValueAndKeepsTheSecretWhenTheBodySetsSecretToFalseWithoutTheValue(String secretJson) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);

		MvcTestResult change = change(owner, variable, "{ \"secret\": " + secretJson + " }");

		assertRefusedOnlyFor(change, "value", "missing-field");
		assertUnchanged(variable, before);
	}

	/**
	 * A client that sends the text of its read back with only {@code secret} changed gives the mask as the value. Core
	 * must not replace the secret with that text.
	 */
	@ParameterizedTest(name = "secret as {0}")
	@ValueSource(strings = { "false", "null" })
	void changeNamesTheValueAndKeepsTheSecretWhenTheBodySetsSecretToFalseWithTheMaskAsTheValue(String secretJson) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);

		MvcTestResult change = change(owner, variable, "{ \"secret\": " + secretJson + ", \"value\": \"****\" }");

		assertRefusedOnlyFor(change, "value", "mask-value");
		assertUnchanged(variable, before);
	}

	/**
	 * The new value is an object, which only a global variable that is not secret can have. Without {@code secret},
	 * {@code null} is the default of the addresses, so the last body can give it.
	 */
	@ParameterizedTest(name = "secret as {0}")
	@ValueSource(strings = { "false", "null", "false, \"addresses\": null" })
	void changeShowsTheNewValueAndDeletesTheSecretAndTheAddressesWhenTheBodySetsSecretToFalseWithTheValue(
			String secretJson) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = change(owner, variable,
				"{ \"secret\": " + secretJson + ", \"value\": { \"team\": \"Sales\" } }");

		assertThat(change).as("the change").hasStatusOk();
		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), variable.key());
		for (MvcTestResult response : List.of(change, read)) {
			assertThat(GlobalVariableRequests.valueOf(response)).as("the value")
				.isEqualTo(GlobalVariableRequests.json("{ \"team\": \"Sales\" }"));
			assertThat(response).bodyJson().extractingPath("$.secret").isEqualTo(false);
			assertThat(response).bodyJson().extractingPath("$.addresses").isNull();
		}
		Document stored = storage.variable(variable.key());
		assertThat(stored).as("the stored global variable").containsKey("value");
		assertThat(stored.toJson()).as("the stored global variable")
			.doesNotContain("chat.example.com", variable.secretId());
		assertThat(storage.secretIds()).as("the secrets of the tenant")
			.isEqualTo(without(secretsBefore, variable.secretId()));
		assertThat(namedAtTheirDelete).as("the secrets that a global variable named at their delete").isEmpty();
	}

	/** The value of before was readable for each OpenCelium user with access, so only a new value is a secret. */
	@Test
	void changeKeepsTheNewValueOnlyInTheSecretStorageWhenTheVariableBecomesSecret() {
		LoggedInUser owner = logInAMember();
		String oldValue = marker();
		String newValue = marker();
		String key = makeNotSecret(owner, oldValue);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"secret\": true, \"value\": \"" + newValue
						+ "\", \"addresses\": [ \"https://chat.example.com\" ] }");

		assertShowsASecret(change, owner, key, SHOWN_ADDRESS);
		Set<String> added = storage.secretIds();
		added.removeAll(secretsBefore);
		assertThat(added).as("the new secrets").containsExactly(storage.secretIdOf(key));
		assertThat(storage.plaintextOf(storage.secretIdOf(key))).as("the value in the secret storage")
			.isEqualTo(newValue);
		assertThat(storage.variable(key)).as("the stored global variable").doesNotContainKey("value");
		assertThat(storage.variable(key).toJson()).as("the stored global variable").doesNotContain(oldValue, newValue);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incompleteSecrets")
	void changeNamesEachMissingFieldAndKeepsNothingWhenTheVariableBecomesSecretWithoutIt(String form, String body,
			List<String> missing) {
		LoggedInUser owner = logInAMember();
		String key = makeNotSecret(owner, marker());
		Document before = storage.variable(key);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(change)).as("the errors")
			.containsExactlyInAnyOrderElementsOf(missing.stream()
				.map(field -> Map.<String, Object>of("field", field, "problem", "missing-field"))
				.toList());
		assertThat(storage.variable(key)).as("the stored global variable").isEqualTo(before);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	static Stream<Arguments> incompleteSecrets() {
		return Stream.of(
				arguments("no value", "{ \"secret\": true, \"addresses\": [ \"https://chat.example.com\" ] }",
						List.of("value")),
				arguments("no addresses", "{ \"secret\": true, \"value\": \"Sales\" }", List.of("addresses")),
				arguments("no value and no addresses", "{ \"secret\": true }", List.of("value", "addresses")));
	}

	/**
	 * Each body breaks 1 rule of a secret global variable, so the response has 1 error only. An OpenCelium user can
	 * send the mask of a read back as the value.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThatBreakARule")
	void changeNamesTheFieldAndKeepsTheSecretWhenTheChangeOfASecretBreaksARule(String form, String field,
			String problem, String template, CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);
		String marker = marker();

		MvcTestResult change = change(owner, variable, template.replace("MARKER", marker));

		assertRefusedOnlyFor(change, field, problem);
		assertUnchanged(variable, before);
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker, variable.value());
		assertThat(output.getAll()).as("the log").doesNotContain(marker, variable.value());
	}

	static Stream<Arguments> changesThatBreakARule() {
		return Stream.of(arguments("the mask as the value", "value", "mask-value", "{ \"value\": \"****\" }"),
				arguments("the mask as the value with a new address", "value", "mask-value",
						"{ \"value\": \"****\", \"addresses\": [ \"https://files.example.com\" ] }"),
				arguments("the value null", "value", "wrong-type", "{ \"value\": null }"),
				arguments("an empty text as the value", "value", "outside-limits", "{ \"value\": \"\" }"),
				arguments("a number as the value", "value", "wrong-type", "{ \"value\": 42 }"),
				arguments("an object as the value", "value", "wrong-type",
						"{ \"value\": { \"token\": \"MARKER\" } }"),
				arguments("half of a surrogate pair in the value", "value", "wrong-form",
						"{ \"value\": \"MARKER\\ud83d\" }"),
				arguments("addresses that are null", "addresses", "missing-field",
						"{ \"value\": \"MARKER\", \"addresses\": null }"),
				arguments("no address in the list", "addresses", "outside-limits",
						"{ \"value\": \"MARKER\", \"addresses\": [] }"),
				arguments("21 addresses", "addresses", "outside-limits",
						IntStream.rangeClosed(1, 21)
							.mapToObj(number -> "\"https://chat-" + number + ".example.com\"")
							.collect(Collectors.joining(", ", "{ \"value\": \"MARKER\", \"addresses\": [ ", " ] }"))),
				arguments("a host of 254 characters", "addresses", "outside-limits",
						"{ \"value\": \"MARKER\", \"addresses\": [ \"https://" + GlobalVariableRequests.aHost(254)
								+ "\" ] }"),
				arguments("an address without a scheme", "addresses", "wrong-form",
						"{ \"value\": \"MARKER\", \"addresses\": [ \"files.example.com\" ] }"),
				arguments("an address of a global variable that is not secret any more", "addresses", "not-permitted",
						"{ \"secret\": false, \"value\": \"MARKER\", \"addresses\": [ \"https://a.example.com\" ] }"));
	}

	/** The first body becomes correct with {@code secret} as {@code true}. */
	@Test
	void changeNamesTheAddressesAndKeepsNothingWhenTheVariableIsNotSecret() {
		LoggedInUser owner = logInAMember();
		String key = makeNotSecret(owner, "Support");
		Document before = storage.variable(key);

		for (String body : List.of(
				"{ \"value\": \"Sales\", \"secret\": false, \"addresses\": [ \"https://chat.example.com\" ] }",
				"{ \"value\": \"Sales\", \"addresses\": [ \"https://chat.example.com\" ] }")) {
			MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);

			assertRefusedOnlyFor(change, "addresses", "not-permitted");
			assertThat(storage.variable(key)).as("the stored global variable").isEqualTo(before);
		}
	}

	/** The text {@code ****} is a correct value there, and {@code null} is the default of the addresses. */
	@Test
	void changeKeepsTheMaskAsTheValueWhenTheVariableIsNotSecretAndTheAddressesAreNull() {
		LoggedInUser owner = logInAMember();
		String key = makeNotSecret(owner, "Support");
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"value\": \"****\", \"addresses\": null }");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.secret").isEqualTo(false);
		assertThat(change).bodyJson().extractingPath("$.addresses").isNull();
		assertThat(storage.variable(key)).as("the stored global variable").containsEntry("value", MASK);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/** Core keeps the new secret before the change of the global variable, which then finds the name in use. */
	@Test
	void changeGivesNameInUseAndKeepsTheSecretWhenAnotherVariableHasTheNewName() {
		LoggedInUser owner = logInAMember();
		String inUse = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(inUse, "5").toString()));
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);

		MvcTestResult change = change(owner, variable,
				"{ \"name\": \"" + inUse + "\", \"value\": \"" + marker() + "\" }");

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, "global-variable-name-in-use");
		assertUnchanged(variable, before);
	}

	@Test
	void changeGivesRevisionMismatchAndKeepsTheSecretWhenIfMatchIsAnotherRevisionNumber() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), "\"7\"",
				"{ \"value\": \"" + marker() + "\" }");

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertUnchanged(variable, before);
	}

	/** The database refuses the description of the test with a rule of the collection. */
	@Test
	void changeGivesChangeFailedAndKeepsBothSecretsWhenTheUpdateStopsWithAnError(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);
		String newValue = marker();

		MvcTestResult change;
		storage.setRuleOfTheCollection(new Document("description", new Document("$ne", "refused")));
		try {
			change = change(owner, variable,
					"{ \"description\": \"refused\", \"value\": \"" + newValue + "\" }");
		}
		finally {
			storage.setRuleOfTheCollection(new Document());
		}

		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before.variable());
		assertThat(storage.secretIds()).as("the secrets of the tenant")
			.containsAll(before.secretIds())
			.hasSize(before.secretIds().size() + 1);
		assertThat(output.getAll()).as("the log").doesNotContain(newValue, variable.value());
	}

	@Test
	void changeGivesChangeFailedAndKeepsTheSecretWhenTheSecretStorageRefusesTheNewSecret(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Snapshot before = snapshotOf(variable);
		String newValue = marker();
		willThrow(new DataAccessResourceFailureException("The secret storage does not answer.")).given(secrets)
			.store(any(), any());

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + newValue + "\" }");

		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertUnchanged(variable, before);
		assertThat(output.getAll()).as("the log").doesNotContain(newValue, variable.value());
	}

	/** The late change has the correct revision number at its first check. */
	@Test
	void changeKeepsTheSecretOfTheOtherChangeWhenTheVariableChangesWhileTheBodyArrives() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();
		String valueOfTheOther = marker();
		lateBody.set(() -> assertThat(change(owner, variable, "{ \"value\": \"" + valueOfTheOther + "\" }"))
			.as("the other change")
			.hasStatusOk());

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + marker() + "\" }");

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertSecretIsReplaced(variable, valueOfTheOther, secretsBefore);
	}

	@Test
	void changeGivesAccessDeniedAndKeepsTheSecretWhenTheAccessLevelDropsToViewWhileTheBodyArrives() {
		LoggedInUser sender = logInAMember();
		SecretVariable variable = makeASecret(logInAMember(), ADDRESS);
		setInTheDocument(variable.key(), "acl", List.of(entry(sender, "edit")));
		Set<String> secretsBefore = storage.secretIds();
		lateBody.set(() -> setInTheDocument(variable.key(), "acl", List.of(entry(sender, "view"))));

		MvcTestResult change = change(sender, variable, "{ \"value\": \"" + marker() + "\" }");

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertSecretIsKept(variable, secretsBefore);
	}

	@Test
	void changeGivesNotFoundAndLeavesNoSecretWhenTheOwnerDeletesTheVariableWhileTheBodyArrives() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();
		lateBody.set(() -> assertThat(GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key()))
			.as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT));

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + marker() + "\" }");

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(storage.secretIds()).as("the secrets of the tenant")
			.isEqualTo(without(secretsBefore, variable.secretId()));
	}

	/** No global variable names the replaced secret any more, so the change stays complete. */
	@Test
	void changeGivesTheNewSecretAndWritesOneWarningWhenTheDeleteOfTheReplacedSecretFails(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		String newValue = marker();
		failingDeletes.add(variable.secretId());

		MvcTestResult change = change(owner, variable, "{ \"value\": \"" + newValue + "\" }");

		assertShowsASecret(change, owner, variable.key(), SHOWN_ADDRESS);
		assertThat(storage.plaintextOf(storage.secretIdOf(variable.key()))).as("the value in the secret storage")
			.isEqualTo(newValue);
		assertThat(warningsWith(output, variable.key())).as("the warnings with the global variable key").hasSize(1);
		assertThat(output.getAll()).as("the log").doesNotContain(newValue, variable.value());
	}

	/** An operator can set the loggers of Spring to TRACE, and Spring then writes the text of a body to the log. */
	@Test
	void changeShowsNoSecretInTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		logging.setLogLevel(SPRING_WEB, LogLevel.TRACE);
		SecretVariable variable = makeASecret(owner, ADDRESS);
		String newValue = marker();

		MvcTestResult ofTheValue = change(owner, variable, "{ \"value\": \"" + newValue + "\" }");
		MvcTestResult ofTheDescription = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(),
				SECOND_ETAG, "{ \"description\": \"The token of the chat.\" }");

		assertThat(ofTheValue).as("the change of the value").hasStatusOk();
		assertThat(ofTheDescription).as("the change of the description").hasStatusOk();
		assertThat(output.getAll().lines()).as("the log lines of Spring at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("o.s."));
		for (String value : List.of(variable.value(), newValue)) {
			assertThat(output.getAll()).as("the log").doesNotContain(value)
				.doesNotContainIgnoringCase(Bytes.asHexadecimalNumbers(value))
				.doesNotContain(Bytes.asDecimalNumbers(value));
		}
	}

	@Test
	void deleteRemovesTheSecretAndKeepsTheSecretOfAnotherVariableWhenTheOwnerDeletes() {
		LoggedInUser owner = logInAMember();
		SecretVariable deleted = makeASecret(owner, ADDRESS);
		SecretVariable kept = makeASecret(owner, ADDRESS);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), deleted.key());

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storage.findVariable(deleted.key())).as("the deleted global variable").isNull();
		assertSecretIsKept(kept, without(secretsBefore, deleted.secretId()));
		assertThat(namedAtTheirDelete).as("the secrets that a global variable named at their delete").isEmpty();
	}

	@Test
	void deleteGivesNoContentAndWritesOneWarningWhenTheDeleteOfTheSecretFails(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		failingDeletes.add(variable.secretId());

		MvcTestResult delete = GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storage.findVariable(variable.key())).as("the deleted global variable").isNull();
		assertThat(warningsWith(output, variable.key())).as("the warnings with the global variable key").hasSize(1);
		assertThat(output.getAll()).as("the log").doesNotContain(variable.value());
	}

	@Test
	void deleteKeepsTheSecretWhenTheSenderHasNoAccessOrOnlyTheAccessLevelEdit() {
		LoggedInUser editor = logInAMember();
		LoggedInUser other = logInAMember();
		SecretVariable variable = makeASecret(logInAMember(), ADDRESS);
		setInTheDocument(variable.key(), "acl", List.of(entry(editor, "edit")));
		Snapshot before = snapshotOf(variable);

		LoginRequests.assertProblem(GlobalVariableRequests.delete(mvc, editor.sessionJwt(), variable.key()),
				HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(GlobalVariableRequests.delete(mvc, other.sessionJwt(), variable.key()),
				HttpStatus.NOT_FOUND, NOT_FOUND);

		assertUnchanged(variable, before);
	}

	/** The test moves the global variable to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void changeAndDeleteGiveNotFoundAndKeepTheSecretWhenTheVariableIsInAnotherTenant() {
		LoggedInUser owner = logInAMember();
		SecretVariable variable = makeASecret(owner, ADDRESS);
		setInTheDocument(variable.key(), "tenantId", "another-tenant");
		Snapshot before = snapshotOf(variable);

		for (String sessionJwt : List.of(owner.sessionJwt(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))) {
			LoginRequests.assertProblem(GlobalVariableRequests.change(mvc, sessionJwt, variable.key(), FIRST_ETAG,
					"{ \"value\": \"" + marker() + "\" }"), HttpStatus.NOT_FOUND, NOT_FOUND);
			LoginRequests.assertProblem(GlobalVariableRequests.delete(mvc, sessionJwt, variable.key()),
					HttpStatus.NOT_FOUND, NOT_FOUND);
		}

		assertUnchanged(variable, before);
	}

	/** The change and a read after it show the mask, the addresses and the second revision number. */
	private void assertShowsASecret(MvcTestResult change, LoggedInUser owner, String key, String... addresses) {
		assertThat(change).as("the change").hasStatusOk();
		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read after the change").hasStatusOk();
		for (MvcTestResult response : List.of(change, read)) {
			assertThat(response.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
				.containsExactly(SECOND_ETAG);
			assertThat(GlobalVariableRequests.valueOf(response)).as("the value")
				.isEqualTo(GlobalVariableRequests.json("\"" + MASK + "\""));
			assertThat(response).bodyJson().extractingPath("$.secret").isEqualTo(true);
			assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(response), "$.addresses"))
				.as("the addresses")
				.containsExactly(addresses);
		}
	}

	/** The tenant has the same secrets as before, and the global variable names the same secret with the same value. */
	private void assertSecretIsKept(SecretVariable variable, Set<String> secretsBefore) {
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
		assertThat(storage.secretIdOf(variable.key())).as("the secret of the global variable")
			.isEqualTo(variable.secretId());
		assertThat(storage.plaintextOf(variable.secretId())).as("the value in the secret storage")
			.isEqualTo(variable.value());
		assertThat(namedAtTheirDelete).as("the secrets that a global variable named at their delete").isEmpty();
	}

	/** The global variable names 1 new secret with the new value, and the replaced secret is gone. */
	private void assertSecretIsReplaced(SecretVariable variable, String newValue, Set<String> secretsBefore) {
		String newSecretId = storage.secretIdOf(variable.key());
		assertThat(secretsBefore).as("the secrets before the change").doesNotContain(newSecretId);
		Set<String> expected = without(secretsBefore, variable.secretId());
		expected.add(newSecretId);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(expected);
		assertThat(storage.plaintextOf(newSecretId)).as("the value in the secret storage").isEqualTo(newValue);
		assertThat(storage.variable(variable.key())).as("the stored global variable").doesNotContainKey("value");
		assertThat(storage.variable(variable.key()).toJson()).as("the stored global variable")
			.doesNotContain(newValue, variable.value());
		assertThat(namedAtTheirDelete).as("the secrets that a global variable named at their delete").isEmpty();
	}

	private Snapshot snapshotOf(SecretVariable variable) {
		return new Snapshot(storage.variable(variable.key()), storage.secretIds());
	}

	private void assertUnchanged(SecretVariable variable, Snapshot before) {
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before.variable());
		assertSecretIsKept(variable, before.secretIds());
	}

	/** The response has the status code 400 and 1 error, with the field and its problem code. */
	private static void assertRefusedOnlyFor(MvcTestResult change, String field, String problem) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_FIELDS);
		assertThat(errorsOf(change)).as("the errors").containsExactly(Map.of("field", field, "problem", problem));
	}

	private void assertThatTheStepRan() {
		assertThat(lateBody.isWaiting()).as("the step still waits for the body").isFalse();
	}

	/** The change with the revision number 1. */
	private MvcTestResult change(LoggedInUser sender, SecretVariable variable, String body) {
		return GlobalVariableRequests.change(mvc, sender.sessionJwt(), variable.key(), FIRST_ETAG, body);
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a secret global variable with a new value and the addresses. */
	private SecretVariable makeASecret(LoggedInUser owner, String... addresses) {
		String value = marker();
		ObjectNode body = GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), value, addresses);
		String key = GlobalVariableRequests
			.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString()));
		return new SecretVariable(key, value, storage.secretIdOf(key));
	}

	/** Makes a global variable that is not secret, with the text as the value, and gives its key. */
	private String makeNotSecret(LoggedInUser owner, String value) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"" + value + "\"").toString()));
	}

	private static Document entry(LoggedInUser user, String level) {
		return new Document("kind", "user").append("userId", user.userId()).append("level", level);
	}

	/** Sets a field in the document of the global variable, for a state that no request of the tests gives. */
	private void setInTheDocument(String key, String field, Object value) {
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the changed documents").isEqualTo(1);
	}

	/** Replaces the stored addresses with 1 address whose host is longer than a request can give it. */
	private String storeALongAddress(SecretVariable variable) {
		String address = "https://" + GlobalVariableRequests.aHost(254) + ":443";
		setInTheDocument(variable.key(), "addresses", List.of(address));
		return address;
	}

	private static Set<String> without(Set<String> ids, String removed) {
		Set<String> rest = new HashSet<>(ids);
		rest.remove(removed);
		return rest;
	}

	/** The log lines at the level WARN that name the global variable by its key. */
	private static List<String> warningsWith(CapturedOutput output, String key) {
		return output.getAll().lines().filter(line -> line.contains(key) && line.contains(" WARN ")).toList();
	}

	private static List<Map<String, Object>> errorsOf(MvcTestResult change) {
		return JsonPath.read(LoginRequests.bodyOf(change), "$.errors[*]");
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

	/**
	 * A secret global variable after its make.
	 *
	 * @param key      the global variable key
	 * @param value    the value of the make
	 * @param secretId the ID of its secret in the secret storage
	 */
	private record SecretVariable(String key, String value, String secretId) {

	}

	/**
	 * The stored state before a request.
	 *
	 * @param variable  the document of the global variable
	 * @param secretIds the ID of each secret of the tenants
	 */
	private record Snapshot(Document variable, Set<String> secretIds) {

	}

}
