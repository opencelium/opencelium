package io.opencelium.core.connector.edit;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.connector.shared.ConnectorBodyLimitAdvice;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/**
 * The owner or the tenant admin deletes 1 connector with {@code DELETE /api/connectors/{key}}, or a list of
 * connectors with {@code POST /api/connectors/delete} and the body {@code {"keys": [...]}} with 1 to {@value #MAX_KEYS}
 * connector keys. A delete needs no header {@code If-Match}. The response has the status code 204. After the delete,
 * the read of each deleted connector gives the status code 404 and the error {@code connector-not-found}, the database
 * keeps no document of it, and the secret storage keeps none of its secrets. Core deletes each secret only after no
 * connector document names it. The other connectors stay with their secrets. A connector key that the body names 2
 * times counts 1 time. A secret delete that fails after the connector is gone leaves the delete complete: the response
 * is 204, core deletes each other secret, and it writes 1 warning with the connector key and the number of secrets
 * that stay, and no secret ID.
 * <p>
 * Core refuses a delete and deletes nothing, so that a read after it and the secrets of the tenant are the same as
 * before it:
 * <ul>
 * <li>A list with a connector key that no connector has gets 404 and {@code connector-not-found}, whose field
 * {@code keys} names the unknown key.</li>
 * <li>A body of another form gets 400 and {@code invalid-delete-request}.</li>
 * <li>An OpenCelium user without an access level on the connector gets the response of a connector key that no
 * connector has: 404 and {@code connector-not-found}, and for a list the field {@code keys} names the connector.</li>
 * </ul>
 * The default admin of the setup has the role {@code ADMIN} and is the tenant admin; the other OpenCelium users of the
 * tests have the role {@code MEMBER}. The invoker of the tests has the protected items {@code apiKey}, required, and
 * {@code $secret}, so each connector of the tests has 2 secrets.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorDeleteTest {

	private static final String CONNECTORS = "connectors";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String NOT_FOUND_CODE = "connector-not-found";

	private static final String INVALID_DELETE_REQUEST_CODE = "invalid-delete-request";

	/** The largest number of connector keys of 1 delete. */
	private static final int MAX_KEYS = 100;

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorDeleteTest.class, () -> dataDir);
	}

	/** The secret storage of the application, which records each secret delete and fails the ones of a test. */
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

	/** Each secret ID that a connector document still named when core deleted the secret. */
	private final List<String> namedAtTheirDelete = new ArrayList<>();

	/** The secret IDs whose delete fails, with a text that names the secret ID. */
	private final Set<String> failingDeletes = new HashSet<>();

	@BeforeEach
	void recordEachSecretDelete() {
		willAnswer(call -> {
			SecretReference reference = call.getArgument(0);
			if (mongo.getCollection(CONNECTORS).countDocuments(new Document("values.secretId", reference.id())) > 0) {
				namedAtTheirDelete.add(reference.id());
			}
			if (failingDeletes.contains(reference.id())) {
				throw new IllegalStateException(
						"The secret storage refuses the delete of the secret " + reference.id() + ".");
			}
			return call.callRealMethod();
		}).given(secrets).delete(any());
	}

	@Test
	void deleteGivesNoContentAndTheConnectorIsGoneWithItsSecretsWhenTheOwnerDeletesOneConnector() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String deleted = make(owner, "Desk Prod");
		String kept = make(owner, "Desk Test");
		Set<String> deletedSecrets = secretIdsOf(deleted);
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.delete(mvc, owner.sessionJwt(), deleted);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), deleted);
		assertKept(owner.sessionJwt(), kept);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.isEqualTo(without(secretsBefore, deletedSecrets));
		assertThat(namedAtTheirDelete).as("the secrets that a connector named at their delete").isEmpty();
	}

	@Test
	void deleteListGivesNoContentAndEachConnectorOfTheListIsGoneWithItsSecretsWhenTheOwnerDeletesTwoOfThreeConnectors() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String first = make(owner, "Desk One");
		String second = make(owner, "Desk Two");
		String third = make(owner, "Desk Three");
		Set<String> deletedSecrets = union(secretIdsOf(first), secretIdsOf(third));
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, owner.sessionJwt(), third, first);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), first);
		assertGone(owner.sessionJwt(), third);
		assertKept(owner.sessionJwt(), second);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.isEqualTo(without(secretsBefore, deletedSecrets));
		assertThat(namedAtTheirDelete).as("the secrets that a connector named at their delete").isEmpty();
	}

	@Test
	void deleteListGivesNoContentAndTheConnectorIsGoneWhenTheBodyNamesTheConnectorKeyTwoTimes() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String twice = make(owner, "Desk Prod");
		String kept = make(owner, "Desk Test");
		Set<String> deletedSecrets = secretIdsOf(twice);
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, owner.sessionJwt(), twice, twice);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), twice);
		assertKept(owner.sessionJwt(), kept);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.isEqualTo(without(secretsBefore, deletedSecrets));
	}

	/** Core examines each connector key of the body before the delete, so the known connectors of the list stay. */
	@Test
	void deleteListGivesConnectorNotFoundThatNamesTheUnknownKeyAndDeletesNothingWhenTheListHasAnUnknownKey()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String first = make(owner, "Desk One");
		String second = make(owner, "Desk Two");
		Read firstBefore = read(owner.sessionJwt(), first);
		Read secondBefore = read(owner.sessionJwt(), second);
		Set<String> secretsBefore = secretIds();
		String unknown = unknownKey();

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, owner.sessionJwt(), first, unknown, second);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the unknown keys")
			.containsExactly(unknown);
		assertUnchanged(owner.sessionJwt(), first, firstBefore);
		assertUnchanged(owner.sessionJwt(), second, secondBefore);
		assertThat(secretIds()).as("the secrets of the tenant after the refused delete").isEqualTo(secretsBefore);
	}

	@Test
	void deleteGivesConnectorNotFoundWhenNoConnectorHasTheKey() {
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult delete = ConnectorRequests.delete(mvc, sender.sessionJwt(), unknownKey());

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
	}

	/** The body has the key of a connector of the owner, so a refused body shows that core deleted nothing. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidBodies")
	void deleteListGivesInvalidDeleteRequestAndDeletesNothingWhenTheBodyIsNotAListOfOneTo100Keys(String form,
			String bodyTemplate) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.deleteWithBody(mvc, owner.sessionJwt(), bodyTemplate.formatted(key));

		LoginRequests.assertProblem(delete, HttpStatus.BAD_REQUEST, INVALID_DELETE_REQUEST_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(secretIds()).as("the secrets of the tenant after the refused delete").isEqualTo(secretsBefore);
	}

	/**
	 * The body names the key of a connector of the owner and is padded with spaces after the JSON value, so only its
	 * length breaks a rule: the body limit of the connector endpoints refuses it before the endpoint reads it.
	 */
	@Test
	void deleteListGivesBodyTooLargeAndDeletesNothingWhenTheBodyIsOneByteAboveTheLimitOf256Kb() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		String body = "{\"keys\": [\"" + key + "\"]}";

		MvcTestResult delete = ConnectorRequests.deleteWithBody(mvc, owner.sessionJwt(),
				body + " ".repeat(ConnectorBodyLimitAdvice.MAX_BODY_BYTES + 1 - body.length()));

		LoginRequests.assertProblem(delete, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(secretIds()).as("the secrets of the tenant after the refused delete").isEqualTo(secretsBefore);
	}

	/** Each body holds {@code %1$s}; the test puts the connector key of the owner in its place. */
	static Stream<Arguments> invalidBodies() {
		String tooManyKeys = Stream
			.concat(Stream.of("%1$s"), IntStream.rangeClosed(1, MAX_KEYS).mapToObj(number -> "key-" + number))
			.map(key -> "\"" + key + "\"")
			.collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
		return Stream.of(arguments("an empty object", "{}"), arguments("no connector key", "{\"keys\": []}"),
				arguments((MAX_KEYS + 1) + " connector keys", tooManyKeys),
				arguments("the field keys with a text in place of a list", "{\"keys\": \"%1$s\"}"),
				arguments("a second key that is a number", "{\"keys\": [\"%1$s\", 42]}"),
				arguments("the field keys 2 times", "{\"keys\": [\"%1$s\"], \"keys\": [\"%1$s\"]}"),
				arguments("a second JSON value after the body", "{\"keys\": [\"%1$s\"]} {}"),
				arguments("the field keys and an unknown field", "{\"keys\": [\"%1$s\"], \"extra\": 1}"));
	}

	/**
	 * The test compares the response with the response for the same connector key after the connector is gone, so
	 * that the 2 responses can be equal in each byte.
	 */
	@Test
	void deleteGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenAnotherOpenCeliumUserDeletesTheConnector()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = make(owner, "Desk Prod");
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult deleteOfAnother = ConnectorRequests.delete(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(deleteOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(secretIds()).as("the secrets of the tenant after the refused delete").isEqualTo(secretsBefore);
		long removed = mongo.getCollection(CONNECTORS).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed connector").isEqualTo(1L);
		MvcTestResult deleteOfUnknown = ConnectorRequests.delete(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(deleteOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(deleteOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(deleteOfUnknown.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(deleteOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(deleteOfUnknown));
	}

	/** The list also has a connector of the sender, which stays too. */
	@Test
	void deleteListGivesConnectorNotFoundThatNamesTheKeyAndDeletesNothingWhenAnotherOpenCeliumUserListsAConnectorOfTheOwner()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner other = anOwnerWithTheConnectorInvoker();
		String ownerKey = make(owner, "Desk Prod");
		String otherKey = make(other, "Desk Prod");
		Read ownerBefore = read(owner.sessionJwt(), ownerKey);
		Read otherBefore = read(other.sessionJwt(), otherKey);
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, other.sessionJwt(), otherKey, ownerKey);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(delete), "$.keys")).as("the unknown keys")
			.containsExactly(ownerKey);
		assertUnchanged(owner.sessionJwt(), ownerKey, ownerBefore);
		assertUnchanged(other.sessionJwt(), otherKey, otherBefore);
		assertThat(secretIds()).as("the secrets of the tenant after the refused delete").isEqualTo(secretsBefore);
	}

	@Test
	void deleteGivesNoContentAndTheConnectorIsGoneWithItsSecretsWhenTheTenantAdminDeletesAConnectorOfAnotherOwner() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, "Desk Prod");
		Set<String> deletedSecrets = secretIdsOf(key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		assertThat(delete).as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), key);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.isEqualTo(without(secretsBefore, deletedSecrets));
	}

	@Test
	void deleteListGivesNoContentAndEachConnectorIsGoneWithItsSecretsWhenTheTenantAdminDeletesConnectorsOfTwoOwners() {
		Owner firstOwner = anOwnerWithTheConnectorInvoker();
		Owner secondOwner = anOwnerWithTheConnectorInvoker();
		String first = make(firstOwner, "Desk Prod");
		String second = make(secondOwner, "Desk Prod");
		Set<String> deletedSecrets = union(secretIdsOf(first), secretIdsOf(second));
		Set<String> secretsBefore = secretIds();

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), first,
				second);

		assertThat(delete).as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(firstOwner.sessionJwt(), first);
		assertGone(secondOwner.sessionJwt(), second);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.isEqualTo(without(secretsBefore, deletedSecrets));
	}

	/**
	 * The delete of 1 secret of the first connector fails after the connectors are gone. No connector names that secret,
	 * so the delete stays complete. The text of the failure names the secret ID, so the log must not hold it.
	 */
	@Test
	void deleteListGivesNoContentAndWritesOneWarningWithTheKeyAndTheCountAndNoSecretIdWhenOneSecretDeleteFails(
			CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String failing = make(owner, "Desk One");
		String other = make(owner, "Desk Two");
		String failingSecret = secretIdOf(failing, "apiKey");
		Set<String> deletedSecrets = without(union(secretIdsOf(failing), secretIdsOf(other)), Set.of(failingSecret));
		Set<String> secretsBefore = secretIds();
		failingDeletes.add(failingSecret);

		MvcTestResult delete = ConnectorRequests.deleteList(mvc, owner.sessionJwt(), failing, other);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner.sessionJwt(), failing);
		assertGone(owner.sessionJwt(), other);
		assertThat(secretIds()).as("the secrets of the tenant after the delete")
			.isEqualTo(without(secretsBefore, deletedSecrets));
		assertThat(warningsWith(output, failing)).as("the warnings with the key of the first connector")
			.singleElement()
			.satisfies(line -> assertThat(line.replace(failing, "")).as("the warning without the connector key")
				.containsPattern("\\b1\\b"));
		assertThat(warningsWith(output, other)).as("the warnings with the key of the second connector").isEmpty();
		assertThat(output.getAll()).as("the log").doesNotContain(failingSecret);
	}

	/** The read of the connector gives 404 and {@code connector-not-found}, and the database keeps no document of it. */
	private void assertGone(String sessionJwt, String key) {
		LoginRequests.assertProblem(ConnectorRequests.read(mvc, sessionJwt, key), HttpStatus.NOT_FOUND,
				NOT_FOUND_CODE);
		assertThat(mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first())
			.as("the stored connector %s", key).isNull();
	}

	/** The read of the connector succeeds. */
	private void assertKept(String sessionJwt, String key) {
		assertThat(ConnectorRequests.read(mvc, sessionJwt, key)).as("the read of the connector %s", key)
			.hasStatusOk();
	}

	/** The read gives the same read form and the same header {@code ETag} as the read before the refused delete. */
	private void assertUnchanged(String sessionJwt, String key, Read before) throws JSONException {
		Read now = read(sessionJwt, key);
		assertThat(now.etag()).as("the header ETag of the read after the refused delete").isEqualTo(before.etag());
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

	/** The secret ID of each stored value of the connector that is in the secret storage. */
	private Set<String> secretIdsOf(String key) {
		Set<String> ids = storedConnector(key).getList("values", Document.class).stream()
			.map(value -> value.getString("secretId"))
			.filter(Objects::nonNull)
			.collect(Collectors.toSet());
		assertThat(ids).as("the secret IDs of the connector %s", key).hasSize(2);
		return ids;
	}

	/** The secret ID that the stored value of the item holds. */
	private String secretIdOf(String key, String item) {
		List<String> ids = storedConnector(key).getList("values", Document.class).stream()
			.filter(value -> item.equals(value.getString("item")))
			.map(value -> value.getString("secretId"))
			.toList();
		assertThat(ids).as("the secret IDs of the stored value of %s", item).singleElement().isNotNull();
		return ids.get(0);
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	/**
	 * A new OpenCelium user, logged in, with the invoker key of its upload of {@link InvokerFiles#connectorExample()}.
	 */
	private Owner anOwnerWithTheConnectorInvoker() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
		return new Owner(user, invokerKey);
	}

	/** Makes a connector of the owner with its invoker and a new value of each protected item, and gives its key. */
	private String make(Owner owner, String name) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body(name, owner.invokerKey(), Map.of("apiKey", secretValue(), "$secret", secretValue()))
			.toString()));
	}

	/** The warnings of the log with the connector key. */
	private static List<String> warningsWith(CapturedOutput output, String key) {
		return output.getAll().lines().filter(line -> line.contains(key) && line.contains(" WARN ")).toList();
	}

	/** @return the IDs without the removed ones */
	private static Set<String> without(Set<String> ids, Set<String> removed) {
		Set<String> result = new HashSet<>(ids);
		result.removeAll(removed);
		return result;
	}

	/** @return the IDs of both sets */
	private static Set<String> union(Set<String> first, Set<String> second) {
		Set<String> result = new HashSet<>(first);
		result.addAll(second);
		return result;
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
	 * @param invokerKey the invoker key of its invoker of the connector tests
	 */
	private record Owner(LoggedInUser user, String invokerKey) {

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

}
