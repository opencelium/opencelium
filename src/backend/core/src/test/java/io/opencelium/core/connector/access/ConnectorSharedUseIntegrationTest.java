package io.opencelium.core.connector.access;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An ACL entry of a connector gives its OpenCelium user an access level on the other endpoints of the connectors. Each
 * access level contains the access levels before it: {@code view} permits the read, {@code edit} the 2 changes,
 * {@code delete} the 2 deletes. Each access level reads the read form of the owner, with each kept credential as
 * {@code ****}. A sender with an access level that is too low gets the status code 403 with {@code access-denied}, also
 * without the header {@code If-Match} or with an old revision number, and core changes nothing. A delete of a list
 * with 1 such connector key deletes nothing, and the field {@code keys} names the key.
 * <p>
 * An OpenCelium user with {@code edit} or {@code admin} is not the owner: a change of a value must give each kept
 * credential again, also a change that turns the TLS certificate check off. Without them, core keeps nothing, the
 * secrets of the tenant stay as they are, and the response is 400 with {@code invalid-connector} and the problem code
 * {@code kept-credential} for each kept credential. A change of the fields by such a user counts the connector names
 * of the owner: a name of another connector of the owner gets 409 with {@code connector-name-in-use}.
 * <p>
 * A share of a connector gives no access level on its invoker. An OpenCelium user with {@code edit} and no access to
 * the invoker changes the fields; a change of the values gets 404 with {@code invoker-not-found} and the invoker key
 * in {@code keys}, before 428 and 412; the read of the invoker gets 404. An OpenCelium user without an access level on
 * a connector that has an ACL entry for another OpenCelium user gets the response of an unknown connector key at each
 * endpoint of the connectors, also at the 2 access endpoints and for a change without {@code If-Match}.
 * <p>
 * A test gives each ACL entry through the share endpoint of the connector, and the access level {@code view} on an
 * invoker through the share endpoint of the invoker. The OpenCelium users of the tests have the role {@code MEMBER}.
 * The invoker of the tests is {@link InvokerFiles#connectorExample()}, with the protected items {@code apiKey},
 * required, and {@code $secret}, and the public item {@code team} without a default.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorSharedUseIntegrationTest {

	private static final String CONNECTORS = "connectors";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NOT_FOUND_CODE = "connector-not-found";

	private static final String ACCESS_DENIED_CODE = "access-denied";

	private static final String INVALID_CODE = "invalid-connector";

	private static final String KEPT_CREDENTIAL = "kept-credential";

	private static final String MASK = "****";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSharedUseIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit", "delete", "admin" })
	void readGivesTheReadFormOfTheOwnerWithTheMaskOfEachKeptCredentialWhenTheReaderHasAnEntry(String level)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String apiKey = secretValue();
		String secret = secretValue();
		String key = make(owner, "Desk Prod", Map.of("apiKey", apiKey, "$secret", secret, "team", "blue"));
		assertShared(owner, key, ben, level);
		Read ofTheOwner = read(owner.sessionJwt(), key);

		MvcTestResult read = ConnectorRequests.read(mvc, ben.sessionJwt(), key);

		assertThat(read).as("the read of the user with the entry %s", level).hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag")
			.containsExactly(ofTheOwner.etag());
		String body = LoginRequests.bodyOf(read);
		JSONAssert.assertEquals(ofTheOwner.body(), body, JSONCompareMode.STRICT);
		assertThat(JsonPath.<String>read(body, "$.values.apiKey")).as("the value of apiKey").isEqualTo(MASK);
		assertThat(JsonPath.<String>read(body, "$.values['$secret']")).as("the value of $secret").isEqualTo(MASK);
		assertThat(body).as("the body of the read").doesNotContain(apiKey).doesNotContain(secret);
	}

	/** The user with the entry has no access level on the invoker; the change of the fields does not need it. */
	@Test
	void changeFieldsGivesTheReadFormWithTheNewNameAndTheNextEtagWhenTheEntryIsEditAndTheSenderHasNoAccessToTheInvoker() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, key, ben, "edit");

		MvcTestResult change = ConnectorRequests.changeFields(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				nameBody("Desk Stage"));

		assertThat(change).as("the change of the user with the entry edit").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertThat(change).bodyJson().extractingPath("$.name").isEqualTo("Desk Stage");
		assertThat(change).bodyJson().extractingPath("$.owner").isEqualTo(owner.username());
		Read ofTheOwner = read(owner.sessionJwt(), key);
		assertThat(ofTheOwner.etag()).as("the header ETag of the read of the owner").isEqualTo(SECOND_ETAG);
		assertThat(JsonPath.<String>read(ofTheOwner.body(), "$.name")).as("the name in the read of the owner")
			.isEqualTo("Desk Stage");
	}

	/** The user with the entry has no access level on the connector {@code Billing} of the owner. */
	@Test
	void changeFieldsGivesConnectorNameInUseAndKeepsNothingWhenTheEntryIsEditAndAnotherConnectorOfTheOwnerHasTheName()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		make(owner, "Billing", Map.of("apiKey", secretValue()));
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, key, ben, "edit");
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				nameBody("billing"));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, "connector-name-in-use");
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void changeFieldsGivesAccessDeniedAndKeepsNothingWhenTheEntryOfTheSenderIsBelowEdit(String level)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, key, ben, level);
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeFields(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				nameBody("Desk Stage"));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The sender has the access level view on the invoker and gives the kept credential. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void changeValuesGivesAccessDeniedAndKeepsNothingWhenTheEntryOfTheSenderIsBelowEdit(String level)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "team", "blue"));
		assertShared(owner, key, ben, level);
		assertInvokerShared(owner, ben, "view");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red", "apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/**
	 * The owner changes the connector first, so the revision number 1 is old. Core examines the access before the
	 * header {@code If-Match}: the old revision number and a request without the header get 403, not 412 or 428.
	 */
	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = FIRST_ETAG)
	void changeFieldsAndChangeValuesGiveAccessDeniedAndKeepNothingWhenTheEntryIsViewAndTheRevisionIsOldOrMissing(
			String ifMatch) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "team", "blue"));
		assertShared(owner, key, ben, "view");
		assertInvokerShared(owner, ben, "view");
		assertThat(ConnectorRequests.changeFields(mvc, owner.sessionJwt(), key, FIRST_ETAG, nameBody("Desk Stage")))
			.as("the change of the owner").hasStatusOk();
		Read before = read(owner.sessionJwt(), key);
		assertThat(before.etag()).as("the header ETag after the change of the owner").isEqualTo(SECOND_ETAG);
		Set<String> secretsBefore = secretIds();

		MvcTestResult fields = ConnectorRequests.changeFields(mvc, ben.sessionJwt(), key, ifMatch,
				nameBody("Desk Test"));
		MvcTestResult values = ConnectorRequests.changeValues(mvc, ben.sessionJwt(), key, ifMatch,
				valuesBody("team", "red", "apiKey", secretValue()).toString());

		LoginRequests.assertProblem(fields, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		LoginRequests.assertProblem(values, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute", "edit" })
	void deleteGivesAccessDeniedAndDeletesNothingWhenTheEntryOfTheSenderIsBelowDelete(String level)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, key, ben, level);
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.delete(mvc, ben.sessionJwt(), key);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
		assertStored(key);
	}

	/** The secret storage keeps the secrets of the tenant before the make: core deletes the secrets of the connector. */
	@Test
	void deleteGivesNoContentAndTheConnectorIsGoneWithItsSecretsWhenTheEntryOfTheSenderIsDelete() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		Set<String> secretsBefore = secretIds();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "$secret", secretValue()));
		assertShared(owner, key, ben, "delete");

		MvcTestResult delete = ConnectorRequests.delete(mvc, ben.sessionJwt(), key);

		assertThat(delete).as("the delete of the user with the entry delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
		assertThat(secretIds()).as("the secrets of the tenant after the delete").isEqualTo(secretsBefore);
	}

	/** The list names an own connector of the sender and a connector of the owner with the entry {@code delete}. */
	@Test
	void deleteListGivesNoContentAndDeletesBothConnectorsWhenTheListHasAnOwnConnectorAndADeleteEntry() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner ben = anOwnerWithTheConnectorInvoker();
		Set<String> secretsBefore = secretIds();
		String ownKey = make(ben, "Desk Own", Map.of("apiKey", secretValue()));
		String sharedKey = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, sharedKey, ben.user(), "delete");

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, ben.sessionJwt(), ownKey, sharedKey);

		assertThat(delete).as("the delete of the list").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(ben, ownKey);
		assertGone(owner, sharedKey);
		assertThat(secretIds()).as("the secrets of the tenant after the delete").isEqualTo(secretsBefore);
	}

	/**
	 * The list names an own connector of the sender and the connector with the entry {@code view}. Core examines each
	 * key before the delete, so the own connector stays too.
	 */
	@Test
	void deleteListGivesAccessDeniedThatNamesTheKeyAndDeletesNothingWhenTheListHasAnOwnConnectorAndAViewEntry() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner ben = anOwnerWithTheConnectorInvoker();
		String ownKey = make(ben, "Desk Own", Map.of("apiKey", secretValue()));
		String viewKey = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, viewKey, ben.user(), "view");
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, ben.sessionJwt(), ownKey, viewKey);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED_CODE);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the refused keys")
			.containsExactly(viewKey);
		read(ben.sessionJwt(), ownKey);
		read(owner.sessionJwt(), viewKey);
		assertStored(ownKey);
		assertStored(viewKey);
		assertThat(secretIds()).as("the secrets of the tenant after the refused delete").isEqualTo(secretsBefore);
	}

	/** The sender has the access level view on the invoker and gives each kept credential. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "edit", "admin" })
	void changeValuesGivesTheReadFormWithTheNewValueWhenTheSenderWithAnEntryGivesEachKeptCredential(String level) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "$secret", secretValue(), "team",
				"blue"));
		assertShared(owner, key, ben, level);
		assertInvokerShared(owner, ben, "view");

		MvcTestResult change = ConnectorRequests.changeValues(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red", "apiKey", secretValue(), "$secret", secretValue()).toString());

		assertThat(change).as("the change of the user with the entry %s", level).hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		Read ofTheOwner = read(owner.sessionJwt(), key);
		assertThat(JsonPath.<String>read(ofTheOwner.body(), "$.values.team")).as("the value of team")
			.isEqualTo("red");
		assertThat(ofTheOwner.etag()).as("the header ETag of the read of the owner").isEqualTo(SECOND_ETAG);
	}

	/** The invoker lists {@code apiKey} before {@code $secret}. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "edit", "admin" })
	void changeValuesGivesInvalidConnectorNamingEachKeptCredentialAndKeepsNothingWhenTheSenderWithAnEntryChangesAPublicValueWithoutThem(
			String level) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "$secret", secretValue(), "team",
				"blue"));
		assertShared(owner, key, ben, level);
		assertInvokerShared(owner, ben, "view");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red").toString());

		assertItemErrors(change, "[{\"item\": \"apiKey\", \"problem\": \"" + KEPT_CREDENTIAL + "\"},"
				+ " {\"item\": \"$secret\", \"problem\": \"" + KEPT_CREDENTIAL + "\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "edit", "admin" })
	void changeValuesGivesInvalidConnectorWithKeptCredentialAndKeepsNothingWhenTheSenderWithAnEntryTurnsTheTlsCertificateCheckOffWithoutIt(
			String level) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, key, ben, level);
		assertInvokerShared(owner, ben, "view");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, ben.sessionJwt(), key, FIRST_ETAG,
				"{\"tlsCertificateCheck\": false}");

		assertItemErrors(change, "[{\"item\": \"apiKey\", \"problem\": \"" + KEPT_CREDENTIAL + "\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The 404 of the invoker comes before the header {@code If-Match}: also without it and with another number. */
	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = { FIRST_ETAG, "\"9\"" })
	void changeValuesGivesInvokerNotFoundWithTheInvokerKeyAndKeepsNothingWhenTheEntryIsEditAndTheSenderHasNoAccessToTheInvoker(
			String ifMatch) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "team", "blue"));
		assertShared(owner, key, ben, "edit");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, ben.sessionJwt(), key, ifMatch,
				valuesBody("team", "red", "apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "invoker-not-found");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(change), "$.keys")).as("the invoker keys")
			.containsExactly(owner.invokerKey());
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The read of the connector shows the invoker key; the invoker does not exist for the user with the entry. */
	@Test
	void readInvokerGivesInvokerNotFoundWhenTheSenderHasAnEditEntryOnAConnectorOfTheInvokerOnly() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue()));
		assertShared(owner, key, ben, "edit");
		Read connector = read(ben.sessionJwt(), key);
		assertThat(JsonPath.<String>read(connector.body(), "$.invoker")).as("the invoker key of the connector")
			.isEqualTo(owner.invokerKey());

		MvcTestResult read = InvokerRequests.read(mvc, ben.sessionJwt(), owner.invokerKey());

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "invoker-not-found");
	}

	/**
	 * The connector has an ACL entry {@code admin} for the OpenCelium user carl, and none for ben. Each request of ben
	 * gets the response that the same request gets after the owner deletes the connector, so that the responses can be
	 * equal in each byte, and the requests of ben change nothing.
	 */
	@Test
	void eachConnectorRequestGivesTheResponseOfAnUnknownKeyAndKeepsNothingWhenOnlyAnotherUserHasAnEntry()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser ben = logInANewUser();
		LoggedInUser carl = logInANewUser();
		String key = make(owner, "Desk Prod", Map.of("apiKey", secretValue(), "team", "blue"));
		assertShared(owner, key, carl, "admin");
		Read before = read(owner.sessionJwt(), key);
		String accessBefore = accessOf(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		Map<String, Supplier<MvcTestResult>> requests = requestsOf(ben, key, usernameOf(ben));

		Map<String, MvcTestResult> withoutAccess = send(requests);

		assertKeptNothing(owner, key, before, secretsBefore);
		assertThat(accessOf(owner.sessionJwt(), key)).as("the read of the access").isEqualTo(accessBefore);
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);
		Map<String, MvcTestResult> ofAnUnknownKey = send(requests);
		for (String request : requests.keySet()) {
			MvcTestResult refused = withoutAccess.get(request);
			MvcTestResult unknown = ofAnUnknownKey.get(request);
			LoginRequests.assertProblem(unknown, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
			assertThat(refused).as("the %s without access", request).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(refused.getResponse().getContentType()).as("the media type of the %s", request)
				.isEqualTo(unknown.getResponse().getContentType());
			assertThat(refused.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the %s", request)
				.isEmpty();
			assertThat(LoginRequests.bodyOf(refused)).as("the body of the %s", request)
				.isEqualTo(LoginRequests.bodyOf(unknown));
		}
	}

	/** The requests of the OpenCelium user to each endpoint of the connector, by a name for the report. */
	private Map<String, Supplier<MvcTestResult>> requestsOf(LoggedInUser user, String key, String username) {
		String fields = nameBody("Desk Stage");
		String values = valuesBody("team", "red", "apiKey", secretValue()).toString();
		Map<String, Supplier<MvcTestResult>> requests = new LinkedHashMap<>();
		requests.put("read", () -> ConnectorRequests.read(mvc, user.sessionJwt(), key));
		requests.put("change of the fields", () -> ConnectorRequests.changeFields(mvc, user.sessionJwt(), key,
				FIRST_ETAG, fields));
		requests.put("change of the fields without If-Match", () -> ConnectorRequests.changeFields(mvc,
				user.sessionJwt(), key, null, fields));
		requests.put("change of the values", () -> ConnectorRequests.changeValues(mvc, user.sessionJwt(), key,
				FIRST_ETAG, values));
		requests.put("change of the values without If-Match", () -> ConnectorRequests.changeValues(mvc,
				user.sessionJwt(), key, null, values));
		requests.put("delete", () -> ConnectorRequests.delete(mvc, user.sessionJwt(), key));
		requests.put("delete of a list", () -> ConnectorRequests.deleteList(mvc, user.sessionJwt(), key));
		requests.put("read of the access", () -> ConnectorRequests.readAccess(mvc, user.sessionJwt(), key));
		requests.put("share", () -> ConnectorRequests.share(mvc, user.sessionJwt(), key,
				InvokerRequests.shareBody(username, "admin")));
		return requests;
	}

	private static Map<String, MvcTestResult> send(Map<String, Supplier<MvcTestResult>> requests) {
		Map<String, MvcTestResult> results = new LinkedHashMap<>();
		requests.forEach((name, request) -> results.put(name, request.get()));
		return results;
	}

	/** The owner of the connector gives the OpenCelium user the access level with a share that must succeed. */
	private void assertShared(Owner owner, String key, LoggedInUser user, String level) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share of the connector with the level %s", level).hasStatusOk();
	}

	/** The owner of the invoker gives the OpenCelium user the access level on it with a share that must succeed. */
	private void assertInvokerShared(Owner owner, LoggedInUser user, String level) {
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), owner.invokerKey(),
				InvokerRequests.shareBody(usernameOf(user), level)))
			.as("the share of the invoker with the level %s", level).hasStatusOk();
	}

	/** The body of the read of the access by the OpenCelium user, which must succeed. */
	private String accessOf(String sessionJwt, String key) {
		MvcTestResult access = ConnectorRequests.readAccess(mvc, sessionJwt, key);
		assertThat(access).as("the read of the access").hasStatusOk();
		return LoginRequests.bodyOf(access);
	}

	/** The response is {@code invalid-connector} with exactly these item errors, in this order. */
	private static void assertItemErrors(MvcTestResult change, String errors) throws JSONException {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CODE);
		JSONAssert.assertEquals(errors, JSON.readTree(LoginRequests.bodyOf(change)).get("errors").toString(),
				JSONCompareMode.STRICT);
	}

	/**
	 * The read of the owner gives the same read form and the same header {@code ETag} as the read before the refused
	 * request, and the secrets of the tenant are the same.
	 */
	private void assertKeptNothing(Owner owner, String key, Read before, Set<String> secretsBefore)
			throws JSONException {
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(secretIds()).as("the secrets of the tenant after the refused request").isEqualTo(secretsBefore);
	}

	/** The read gives the same read form and the same header {@code ETag} as the read before the refused request. */
	private void assertUnchanged(String sessionJwt, String key, Read before) throws JSONException {
		Read now = read(sessionJwt, key);
		assertThat(now.etag()).as("the header ETag of the read after the refused request").isEqualTo(before.etag());
		JSONAssert.assertEquals(before.body(), now.body(), JSONCompareMode.STRICT);
	}

	/** The read of the owner gives 404, and the database keeps no document with the connector key. */
	private void assertGone(Owner owner, String key) {
		LoginRequests.assertProblem(ConnectorRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND_CODE);
		assertThat(mongo.getCollection(CONNECTORS).countDocuments(new Document("_id", key)))
			.as("the stored documents of the deleted connector %s", key).isZero();
	}

	/** The database keeps the connector document with the connector key. */
	private void assertStored(String key) {
		assertThat(mongo.getCollection(CONNECTORS).countDocuments(new Document("_id", key)))
			.as("the stored documents of the connector %s", key).isEqualTo(1L);
	}

	/** The read of the connector, which must succeed with 1 header {@code ETag}. */
	private Read read(String sessionJwt, String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, sessionJwt, key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		List<String> etags = read.getResponse().getHeaders(HttpHeaders.ETAG);
		assertThat(etags).as("the header ETag of the read").hasSize(1);
		return new Read(LoginRequests.bodyOf(read), etags.get(0));
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	/**
	 * A new OpenCelium user, logged in, with its username and the invoker key of its upload of
	 * {@link InvokerFiles#connectorExample()}.
	 */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = logInANewUser();
		String invokerKey = InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
		return new Owner(user, usernameOf(user), invokerKey);
	}

	/** Makes a connector of the owner with its invoker, the connector name and the values, and gives its key. */
	private String make(Owner owner, String name, Map<String, String> values) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, owner.invokerKey(), values).toString()));
	}

	private LoggedInUser logInANewUser() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The username of the OpenCelium user as the database holds it now, read without the tenant limit. */
	private String usernameOf(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user").isNotNull();
		return stored.username();
	}

	/** A body of a change of the name only; the name must need no JSON escape. */
	private static String nameBody(String name) {
		return "{\"name\": \"" + name + "\"}";
	}

	/**
	 * @param namesAndTexts pairs of an item name and its text
	 * @return the body {@code {"values": {...}}} of a change
	 */
	private static ObjectNode valuesBody(String... namesAndTexts) {
		ObjectNode body = JSON.createObjectNode();
		ObjectNode values = body.putObject("values");
		for (int i = 0; i < namesAndTexts.length; i += 2) {
			values.put(namesAndTexts[i], namesAndTexts[i + 1]);
		}
		return body;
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
