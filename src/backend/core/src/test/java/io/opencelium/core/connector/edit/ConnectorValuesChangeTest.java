package io.opencelium.core.connector.edit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.connector.shared.ConnectorBodyLimitAdvice;
import io.opencelium.core.setup.steps.SetupContext;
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
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner or the tenant admin changes the values and the TLS certificate check of a connector with
 * {@code PATCH /api/connectors/{key}/values} and the header {@code If-Match} with the revision number of a read. Only
 * the items of the body change: a text replaces the value of an item, {@code null} removes it, and each other item
 * keeps its value. The response has the status code 200, the read form of the changed connector, and the next
 * revision number in the header {@code ETag}, and a read after the change gives the same. A new protected value is 1
 * new secret, and core deletes each replaced or removed secret, so the secret storage keeps only the current secrets
 * of the connector. The field {@code values} of a response and the log hold no protected value. For
 * {@code tlsCertificateCheck}, {@code null} gives the default {@code true}, and a body without it keeps the stored
 * value. A change that turns the check off writes 1 warning with the connector key and the usernames of the owner and
 * of the sender.
 * <p>
 * The tenant admin is not the owner: a change of a value must give each kept credential again, as a text or as
 * {@code null}. A public value counts when its text changes, also to a default of the invoker or by a removal. Core
 * reads no secret, so a text or {@code null} of a protected item counts without a comparison. A change that turns the
 * TLS certificate check off also counts. The owner gives no kept credential again.
 * <p>
 * Core refuses a change and keeps nothing, so that a read after it and the secrets of the tenant are the same as
 * before it:
 * <ul>
 * <li>A value that breaks a value rule, or a missing kept credential, gets 400 and {@code invalid-connector}, whose
 * field {@code errors} names each item with its problem code.</li>
 * <li>A field other than {@code values}, {@code tlsCertificateCheck} and {@code acceptAddresses}, for example
 * {@code timeoutSeconds} or {@code name}, gets 400 with the problem code {@code unknown-field}, and a field of a wrong
 * JSON type gets {@code wrong-type}.</li>
 * <li>A body with a media type other than {@code application/merge-patch+json} and {@code application/json} gets 415
 * and {@code unsupported-media-type}, and a body above 256 KB gets 413 and {@code body-too-large}. Neither response
 * nor the log holds a value of the body.</li>
 * <li>Without {@code If-Match}, or with {@code *}, the change gets 428 and {@code revision-required}; with a revision
 * number other than the stored one, or a weak entity tag, 412 and {@code revision-mismatch}.</li>
 * <li>An OpenCelium user without an access level on the connector gets the response of a connector key that no
 * connector has, 404 and {@code connector-not-found}.</li>
 * <li>A sender without the access level {@code view} on the invoker gets 404 and {@code invoker-not-found} with the
 * invoker key in {@code keys}.</li>
 * </ul>
 * The status codes come in this order: 404 of the connector, 404 of the invoker, then 428 and 412, then 400. The
 * default admin of the setup has the role {@code ADMIN} and is the tenant admin; the other OpenCelium users of the
 * tests have the role {@code MEMBER}. The invoker of the tests has the public items {@code url}, required with a
 * default, {@code label} with a default, {@code team} without a default and {@code api.version} with a default, the
 * protected items {@code apiKey}, required, and {@code $secret}, and the private item {@code authorization}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorValuesChangeTest {

	private static final String CONNECTORS = "connectors";

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String NOT_FOUND_CODE = "connector-not-found";

	private static final String INVOKER_NOT_FOUND_CODE = "invoker-not-found";

	private static final String INVALID_CODE = "invalid-connector";

	private static final String REVISION_REQUIRED_CODE = "revision-required";

	private static final String REVISION_MISMATCH_CODE = "revision-mismatch";

	private static final String KEPT_CREDENTIAL = "kept-credential";

	/** The default value of the item {@code label} without its escapes. */
	private static final String LABEL_DEFAULT = "Desk {eu:1}";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final SecureRandom RANDOM = new SecureRandom();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorValuesChangeTest.class, () -> dataDir);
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
	SecretProvider secrets;

	@Test
	void changeValuesGivesTheReadFormAndTheNextEtagAndKeepsEachOtherValueWhenTheOwnerChangesOnePublicItem()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		String key = make(owner, Map.of("apiKey", apiKey, "$secret", secretValue(), "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		assertThat(before.etag()).as("the header ETag of the read before the change").isEqualTo(FIRST_ETAG);
		String apiKeySecret = secretIdOf(key, "apiKey");
		String otherSecret = secretIdOf(key, "$secret");
		Set<String> secretsBefore = secretIds();
		String expected = withValue(before.body(), "team", "red");

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red").toString());

		assertThat(change).as("the change").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		Read after = read(owner.sessionJwt(), key);
		assertThat(after.etag()).as("the header ETag of the read after the change").isEqualTo(SECOND_ETAG);
		JSONAssert.assertEquals(expected, after.body(), JSONCompareMode.STRICT);
		assertThat(secretIdOf(key, "apiKey")).as("the secret of apiKey after the change").isEqualTo(apiKeySecret);
		assertThat(secretIdOf(key, "$secret")).as("the secret of $secret after the change").isEqualTo(otherSecret);
		assertThat(secretIds()).as("the secrets of the tenant after the change").isEqualTo(secretsBefore);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(apiKey);
	}

	@Test
	void changeValuesDeletesTheReplacedSecretAndKeepsTheNewValueOnlyInTheSecretStorageWhenTheOwnerReplacesAProtectedValue(
			CapturedOutput output) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String oldApiKey = secretValue();
		String key = make(owner, Map.of("apiKey", oldApiKey));
		Read before = read(owner.sessionJwt(), key);
		String oldSecret = secretIdOf(key, "apiKey");
		Set<String> secretsBefore = secretIds();
		String newApiKey = secretValue();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("apiKey", newApiKey).toString());

		assertThat(change).as("the change").hasStatusOk();
		JSONAssert.assertEquals(before.body(), LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		String newSecret = secretIdOf(key, "apiKey");
		assertThat(newSecret).as("the secret of apiKey after the change").isNotEqualTo(oldSecret);
		assertThat(secretIds()).as("the secrets of the tenant after the change")
			.isEqualTo(replaced(secretsBefore, Set.of(oldSecret), Set.of(newSecret)));
		assertThat(readSecret(newSecret)).as("the value of the new secret").isEqualTo(newApiKey);
		assertThat(storedConnector(key).toJson()).as("the stored connector").doesNotContain(newApiKey)
			.doesNotContain(oldApiKey);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(newApiKey)
			.doesNotContain(oldApiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(newApiKey).doesNotContain(oldApiKey);
	}

	@Test
	void changeValuesRemovesTheValueAndDeletesItsSecretWhenTheOwnerGivesNullForAnOptionalProtectedItem()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "$secret", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		String removedSecret = secretIdOf(key, "$secret");
		Set<String> secretsBefore = secretIds();
		String expected = withValue(before.body(), "$secret", null);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("$secret", null).toString());

		assertThat(change).as("the change").hasStatusOk();
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected, read(owner.sessionJwt(), key).body(), JSONCompareMode.STRICT);
		assertThat(secretIds()).as("the secrets of the tenant after the change")
			.isEqualTo(replaced(secretsBefore, Set.of(removedSecret), Set.of()));
		assertThat(storedItems(key)).as("the items of the stored values").doesNotContain("$secret");
	}

	/**
	 * Each body also has a valid new value of {@code $secret}, which core does not keep either: the secret storage gets
	 * no new secret.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valueRuleBreaks")
	void changeValuesGivesInvalidConnectorNamingTheItemAndKeepsNothingWhenAValueBreaksARule(String form, String item,
			Object value, String problem) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "$secret", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		ObjectNode body = valuesBody("$secret", secretValue());
		ObjectNode values = (ObjectNode) body.get("values");
		if (value == null) {
			values.putNull(item);
		}
		else {
			values.set(item, JSON.valueToTree(value));
		}

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				body.toString());

		assertItemErrors(change, "[{\"item\": \"" + item + "\", \"problem\": \"" + problem + "\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	static Stream<Arguments> valueRuleBreaks() {
		return Stream.of(arguments("the mask as a protected value", "apiKey", "****", "mask-value"),
				arguments("null for the required protected item", "apiKey", null, "missing-value"),
				arguments("a value for a private item", "authorization", "Bearer x", "private-item"),
				arguments("a name that is no item", "region", "eu", "unknown-item"),
				arguments("a value that is a number", "team", 42, "not-text"),
				arguments("an empty value", "team", "", "empty-value"));
	}

	@Test
	void changeValuesGivesMaskValueAndKeepsTheSecretWhenItsItemIsPublicNowAndTheOwnerSendsTheMaskOfTheReadBack()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String secret = secretValue();
		String key = make(owner, Map.of("apiKey", secretValue(), "$secret", secret));
		replaceTheInvoker(owner, invokerWithThePublicSecretItem());
		Read before = read(owner.sessionJwt(), key);
		String shown = JsonPath.read(before.body(), "$.values['$secret']");
		assertThat(shown).as("the value of $secret in the read").isEqualTo("****");
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("$secret", shown).toString());

		assertItemErrors(change, "[{\"item\": \"$secret\", \"problem\": \"mask-value\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
		assertThat(readSecret(secretIdOf(key, "$secret"))).as("the kept secret").isEqualTo(secret);
	}

	/**
	 * The owner of the connector has the access level view on the invoker of another OpenCelium user at the make, and
	 * the owner of the invoker then removes the share. The 404 of the invoker comes before the header.
	 */
	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = { FIRST_ETAG, "\"9\"" })
	void changeValuesGivesInvokerNotFoundWithTheInvokerKeyAndKeepsNothingWhenTheSenderHasNoViewOnTheInvoker(
			String ifMatch) throws JSONException {
		Owner invokerOwner = anOwnerWithTheConnectorInvoker();
		Owner owner = anOwnerWithTheConnectorInvoker();
		assertThat(share(invokerOwner, owner, "view")).as("the share of the invoker at view").hasStatusOk();
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk Prod", invokerOwner.invokerKey(), Map.of("apiKey", secretValue()))
			.toString()));
		assertThat(share(invokerOwner, owner, "none")).as("the removal of the share").hasStatusOk();
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, ifMatch,
				valuesBody("team", "red", "apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, INVOKER_NOT_FOUND_CODE);
		List<String> keys = JsonPath.read(LoginRequests.bodyOf(change), "$.keys");
		assertThat(keys).as("the invoker keys of the error").containsExactly(invokerOwner.invokerKey());
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The invoker lists {@code apiKey} before {@code $secret}. */
	@Test
	void changeValuesGivesInvalidConnectorNamingEachKeptCredentialAndKeepsNothingWhenTheTenantAdminChangesAPublicValueWithoutThem()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "$secret", secretValue(), "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, valuesBody("team", "red").toString());

		assertItemErrors(change, "[{\"item\": \"apiKey\", \"problem\": \"" + KEPT_CREDENTIAL + "\"},"
				+ " {\"item\": \"$secret\", \"problem\": \"" + KEPT_CREDENTIAL + "\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** Each case changes the connector in a way that needs the kept credential, without it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThatNeedTheKeptCredential")
	void changeValuesGivesInvalidConnectorWithKeptCredentialAndKeepsNothingWhenTheTenantAdminGivesNoToken(String form,
			String body) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "label", "Desk Prod", "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, body);

		assertItemErrors(change, "[{\"item\": \"apiKey\", \"problem\": \"" + KEPT_CREDENTIAL + "\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	static Stream<Arguments> changesThatNeedTheKeptCredential() {
		return Stream.of(arguments("the TLS certificate check off", "{\"tlsCertificateCheck\": false}"),
				arguments("the default of the invoker for label", valuesBody("label", null).toString()),
				arguments("a public value only in the case", valuesBody("label", "desk prod").toString()),
				arguments("the removal of team, without a default", valuesBody("team", null).toString()));
	}

	/** Core reads no secret, so a new text of 1 kept credential is a change that must give the other one. */
	@Test
	void changeValuesGivesInvalidConnectorNamingTheOtherKeptCredentialAndKeepsNothingWhenTheTenantAdminGivesOnlyOneProtectedValue()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "$secret", secretValue(), "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, valuesBody("$secret", secretValue()).toString());

		assertItemErrors(change, "[{\"item\": \"apiKey\", \"problem\": \"" + KEPT_CREDENTIAL + "\"}]");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	@Test
	void changeValuesGivesTheReadFormAndDeletesTheOldSecretWhenTheTenantAdminChangesAPublicValueAndGivesANewToken()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		String oldSecret = secretIdOf(key, "apiKey");
		Set<String> secretsBefore = secretIds();
		String newApiKey = secretValue();
		String expected = withValue(before.body(), "team", "red");

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, valuesBody("team", "red", "apiKey", newApiKey).toString());

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		Read after = read(owner.sessionJwt(), key);
		assertThat(after.etag()).as("the header ETag of the read of the owner").isEqualTo(SECOND_ETAG);
		JSONAssert.assertEquals(expected, after.body(), JSONCompareMode.STRICT);
		String newSecret = secretIdOf(key, "apiKey");
		assertThat(secretIds()).as("the secrets of the tenant after the change")
			.isEqualTo(replaced(secretsBefore, Set.of(oldSecret), Set.of(newSecret)));
		assertThat(readSecret(newSecret)).as("the value of the new secret").isEqualTo(newApiKey);
		assertThat(LoginRequests.bodyOf(change)).as("the body of the change").doesNotContain(newApiKey);
	}

	@Test
	void changeValuesGivesTheReadFormWhenTheTenantAdminGivesNullForTheOptionalKeptCredential() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "$secret", secretValue(), "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		String oldApiKeySecret = secretIdOf(key, "apiKey");
		String removedSecret = secretIdOf(key, "$secret");
		Set<String> secretsBefore = secretIds();
		String expected = withValue(withValue(before.body(), "team", "red"), "$secret", null);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, valuesBody("team", "red", "apiKey", secretValue(), "$secret", null).toString());

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		JSONAssert.assertEquals(expected, LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected, read(owner.sessionJwt(), key).body(), JSONCompareMode.STRICT);
		assertThat(secretIds()).as("the secrets of the tenant after the change").isEqualTo(
				replaced(secretsBefore, Set.of(oldApiKeySecret, removedSecret), Set.of(secretIdOf(key, "apiKey"))));
	}

	/** The owner controls the credentials: a new public value, a default and the TLS certificate check off need none. */
	@Test
	void changeValuesGivesTheReadFormWhenTheOwnerChangesAPublicValueTakesADefaultAndTurnsTheCheckOffWithoutTheToken()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "label", "Desk Prod", "team", "blue"));
		Read before = read(owner.sessionJwt(), key);
		String apiKeySecret = secretIdOf(key, "apiKey");
		ObjectNode expected = (ObjectNode) JSON.readTree(withValue(withValue(before.body(), "team", "red"), "label",
				LABEL_DEFAULT));
		expected.put("tlsCertificateCheck", false);
		ObjectNode body = valuesBody("team", "red", "label", null);
		body.put("tlsCertificateCheck", false);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				body.toString());

		assertThat(change).as("the change of the owner").hasStatusOk();
		JSONAssert.assertEquals(expected.toString(), LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected.toString(), read(owner.sessionJwt(), key).body(), JSONCompareMode.STRICT);
		assertThat(secretIdOf(key, "apiKey")).as("the secret of apiKey after the change").isEqualTo(apiKeySecret);
	}

	/** The tenant admin gives the kept credential again, so core keeps the change. */
	@Test
	void changeValuesWritesOneWarningWithTheUsernamesOfTheOwnerAndTheSenderWhenTheTenantAdminTurnsTheCheckOff(
			CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		String newApiKey = secretValue();
		ObjectNode body = valuesBody("apiKey", newApiKey);
		body.put("tlsCertificateCheck", false);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key,
				FIRST_ETAG, body.toString());

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.tlsCertificateCheck").isEqualTo(false);
		List<String> warnings = output.getAll().lines()
			.filter(line -> line.contains(key) && line.contains(" WARN "))
			.toList();
		assertThat(warnings).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line).contains("\"Desk Prod\"")
				.contains(owner.username())
				.contains(SetupContext.DEFAULT_ADMIN_USERNAME)
				.containsIgnoringCase("TLS"));
		assertThat(output.getAll()).as("the log").doesNotContain(newApiKey);
	}

	/** The change turns off the TLS certificate check, so core writes the warning that names the owner. */
	@Test
	void changeValuesGivesNullInOwnerAndWritesTheTlsWarningWhenTheOwnerDoesNotExistAnyMore(CapturedOutput output)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue(), "team", "blue"));
		ObjectNode expected = (ObjectNode) JSON
			.readTree(withValue(read(owner.sessionJwt(), key).body(), "team", "red"));
		expected.putNull("owner");
		expected.put("tlsCertificateCheck", false);
		StoredConnectors.setMissingOwner(mongo, key);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String newApiKey = secretValue();
		ObjectNode body = valuesBody("team", "red", "apiKey", newApiKey);
		body.put("tlsCertificateCheck", false);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, admin, key, FIRST_ETAG, body.toString());

		assertThat(change).as("the change of the tenant admin").hasStatusOk();
		JSONAssert.assertEquals(expected.toString(), LoginRequests.bodyOf(change), JSONCompareMode.STRICT);
		JSONAssert.assertEquals(expected.toString(), read(admin, key).body(), JSONCompareMode.STRICT);
		assertThat(readSecret(secretIdOf(key, "apiKey"))).as("the value of the new secret").isEqualTo(newApiKey);
		List<String> warnings = output.getAll().lines()
			.filter(line -> line.contains(key) && line.contains(" WARN "))
			.toList();
		assertThat(warnings).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line).contains("of the OpenCelium user (no longer a user)")
				.contains(SetupContext.DEFAULT_ADMIN_USERNAME)
				.doesNotContain(newApiKey));
	}

	@Test
	void changeValuesGivesTheTlsCertificateCheckTrueWhenTheBodyGivesNullForIt() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode make = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue()));
		make.put("tlsCertificateCheck", false);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), make.toString()));

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{\"tlsCertificateCheck\": null}");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.tlsCertificateCheck").isEqualTo(true);
		assertThat(ConnectorRequests.read(mvc, owner.sessionJwt(), key)).bodyJson()
			.extractingPath("$.tlsCertificateCheck")
			.isEqualTo(true);
	}

	@Test
	void changeValuesKeepsTheStoredTlsCertificateCheckWhenTheBodyDoesNotGiveIt() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode make = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue()));
		make.put("tlsCertificateCheck", false);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), make.toString()));

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red").toString());

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.tlsCertificateCheck").isEqualTo(false);
		assertThat(ConnectorRequests.read(mvc, owner.sessionJwt(), key)).bodyJson()
			.extractingPath("$.tlsCertificateCheck")
			.isEqualTo(false);
	}

	/** The second change has the revision number of the read before the first change, and a new value of apiKey. */
	@Test
	void changeValuesGivesRevisionMismatchAndKeepsNothingWhenTheIfMatchIsTheRevisionBeforeAnotherChange()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		assertThat(ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red").toString()))
			.as("the first change")
			.hasStatusOk();
		Read afterFirst = read(owner.sessionJwt(), key);
		Set<String> secretsAfterFirst = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "green", "apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		assertThat(afterFirst.etag()).as("the header ETag after the first change").isEqualTo(SECOND_ETAG);
		assertKeptNothing(owner, key, afterFirst, secretsAfterFirst);
	}

	/** Core compares strongly: a weak entity tag of the stored revision number is no match. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "W/\"1\"", "\"2\"" })
	void changeValuesGivesRevisionMismatchAndKeepsNothingWhenTheIfMatchIsNotTheStrongEtagOfTheStoredRevision(
			String ifMatch) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, ifMatch,
				valuesBody("apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = "*")
	void changeValuesGivesRevisionRequiredAndKeepsNothingWhenTheRequestHasNoIfMatchOrAStar(String ifMatch)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, ifMatch,
				valuesBody("apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The 428 comes before the 400 of the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatBreakARule")
	void changeValuesGivesRevisionRequiredWhenTheRequestHasNoIfMatchAndTheBodyBreaksARule(String form, String body)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, null, body);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_REQUIRED, REVISION_REQUIRED_CODE);
		assertUnchanged(owner.sessionJwt(), key, before);
	}

	/** The 412 comes before the 400 of the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatBreakARule")
	void changeValuesGivesRevisionMismatchWhenTheIfMatchIsAnOldRevisionAndTheBodyBreaksARule(String form, String body)
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		assertThat(ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red").toString()))
			.as("the first change")
			.hasStatusOk();
		Read afterFirst = read(owner.sessionJwt(), key);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);

		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, REVISION_MISMATCH_CODE);
		assertUnchanged(owner.sessionJwt(), key, afterFirst);
	}

	static Stream<Arguments> bodiesThatBreakARule() {
		return Stream.of(arguments("a value rule", valuesBody("apiKey", "****").toString()),
				arguments("a field outside the change", "{\"values\": {\"team\": \"green\"}, \"name\": \"Desk Test\"}"));
	}

	/** Each body also has a valid change of a public value, which core does not keep either. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsOutsideTheChange")
	void changeValuesGivesInvalidConnectorWithUnknownFieldAndKeepsNothingWhenTheBodyHasAFieldOutsideTheChange(
			String field, String value) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		ObjectNode body = valuesBody("team", "red");
		body.set(field, JSON.readTree(value));

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				body.toString());

		assertFieldError(change, field, "unknown-field");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	static Stream<Arguments> fieldsOutsideTheChange() {
		return Stream.of(arguments("timeoutSeconds", "10"), arguments("name", "\"Desk Test\""),
				arguments("invoker", "\"invoker-2\""));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldsOfAWrongType")
	void changeValuesGivesInvalidConnectorWithWrongTypeAndKeepsNothingWhenAFieldHasAWrongJsonType(String form,
			String field, String body) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);

		assertFieldError(change, field, "wrong-type");
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	static Stream<Arguments> fieldsOfAWrongType() {
		return Stream.of(arguments("values that are null", "values", "{\"values\": null}"),
				arguments("values that are a JSON array", "values", "{\"values\": [\"red\"]}"),
				arguments("values that are a text", "values", "{\"values\": \"red\"}"),
				arguments("a TLS certificate check that is a text", "tlsCertificateCheck",
						"{\"values\": {\"team\": \"red\"}, \"tlsCertificateCheck\": \"false\"}"),
				arguments("an acceptance of the addresses that is a text", "acceptAddresses",
						"{\"values\": {\"team\": \"red\"}, \"acceptAddresses\": \"true\"}"),
				arguments("an acceptance of the addresses that is a JSON array", "acceptAddresses",
						"{\"values\": {\"team\": \"red\"}, \"acceptAddresses\": [\"https://desk.example.net\"]}"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/merge-patch+json", "application/json" })
	void changeValuesGivesTheReadFormWhenTheBodyHasAnAcceptedMediaType(String mediaType) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				MediaType.parseMediaType(mediaType),
				valuesBody("team", "red").toString().getBytes(StandardCharsets.UTF_8));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag of the change")
			.containsExactly(SECOND_ETAG);
		assertThat(change).bodyJson().extractingPath("$.values.team").isEqualTo("red");
	}

	/** Core refuses the media type before it reads the body or the connector. */
	@Test
	void changeValuesGivesUnsupportedMediaTypeWithoutAValueOfTheBodyAndKeepsNothingWhenTheBodyIsText(
			CapturedOutput output) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		String newApiKey = secretValue();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				MediaType.TEXT_PLAIN, valuesBody("apiKey", newApiKey).toString().getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(newApiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(newApiKey);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The spaces after the JSON object are a part of the body. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/merge-patch+json", "application/json" })
	void changeValuesGivesBodyTooLargeWithoutAValueOfTheBodyAndKeepsNothingWhenTheBodyIsOneByteAboveTheLimitOf256Kb(
			String mediaType, CapturedOutput output) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		String newApiKey = secretValue();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				MediaType.parseMediaType(mediaType), padded(valuesBody("apiKey", newApiKey).toString(),
						ConnectorBodyLimitAdvice.MAX_BODY_BYTES + 1));

		LoginRequests.assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(newApiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(newApiKey);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The 404 of an unknown connector key comes before the header and before the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsToAnUnknownKey")
	void changeValuesGivesConnectorNotFoundWhenNoConnectorHasTheKey(String form, String ifMatch, String body) {
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);

		MvcTestResult change = ConnectorRequests.changeValues(mvc, sender.sessionJwt(), unknownKey(), ifMatch, body);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(change.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
	}

	static Stream<Arguments> requestsToAnUnknownKey() {
		return Stream.of(arguments("a valid change", FIRST_ETAG, valuesBody("team", "red").toString()),
				arguments("no If-Match", null, valuesBody("team", "red").toString()),
				arguments("a field outside the change", FIRST_ETAG, "{\"name\": \"Desk Test\"}"));
	}

	/**
	 * The test compares the response with the response for the same connector key after the connector is gone, so
	 * that the 2 responses can be equal in each byte. The 404 comes before the header, so a request without
	 * {@code If-Match} gets it too.
	 */
	@ParameterizedTest(name = "If-Match {0}")
	@NullSource
	@ValueSource(strings = FIRST_ETAG)
	void changeValuesGivesTheResponseOfAnUnknownKeyAndKeepsNothingWhenAnotherOpenCeliumUserChangesTheValues(
			String ifMatch) throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();
		String body = valuesBody("team", "red", "apiKey", secretValue()).toString();

		MvcTestResult changeOfAnother = ConnectorRequests.changeValues(mvc, other.sessionJwt(), key, ifMatch, body);

		LoginRequests.assertProblem(changeOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
		long removed = mongo.getCollection(CONNECTORS).deleteOne(new Document("_id", key)).getDeletedCount();
		assertThat(removed).as("the removed connector").isEqualTo(1L);
		MvcTestResult changeOfUnknown = ConnectorRequests.changeValues(mvc, other.sessionJwt(), key, ifMatch, body);
		LoginRequests.assertProblem(changeOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertThat(changeOfAnother.getResponse().getContentType()).as("the media type")
			.isEqualTo(changeOfUnknown.getResponse().getContentType());
		assertThat(changeOfAnother.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").isEmpty();
		assertThat(LoginRequests.bodyOf(changeOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(changeOfUnknown));
	}

	/** An access level on the invoker gives no access level on a connector of that invoker. */
	@Test
	void changeValuesGivesConnectorNotFoundAndKeepsNothingWhenTheSenderHasAnAccessLevelOnTheInvokerButNotOnTheConnector()
			throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner sender = anOwnerWithTheConnectorInvoker();
		assertThat(share(owner, sender, "edit")).as("the share of the invoker at edit").hasStatusOk();
		String key = make(owner, Map.of("apiKey", secretValue()));
		Read before = read(owner.sessionJwt(), key);
		Set<String> secretsBefore = secretIds();

		MvcTestResult change = ConnectorRequests.changeValues(mvc, sender.sessionJwt(), key, FIRST_ETAG,
				valuesBody("team", "red", "apiKey", secretValue()).toString());

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, NOT_FOUND_CODE);
		assertKeptNothing(owner, key, before, secretsBefore);
	}

	/** The response is {@code invalid-connector} with exactly these item errors, in this order. */
	private static void assertItemErrors(MvcTestResult change, String errors) throws JSONException {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_CODE);
		JSONAssert.assertEquals(errors, JSON.readTree(LoginRequests.bodyOf(change)).get("errors").toString(),
				JSONCompareMode.STRICT);
	}

	/** The response is {@code invalid-connector} with exactly 1 error, for the field with the problem code. */
	private static void assertFieldError(MvcTestResult change, String field, String problem) throws JSONException {
		assertItemErrors(change, "[{\"field\": \"" + field + "\", \"problem\": \"" + problem + "\"}]");
	}

	/**
	 * The read gives the same read form and the same header {@code ETag} as the read before the refused change, and
	 * the secrets of the tenant are the same.
	 */
	private void assertKeptNothing(Owner owner, String key, Read before, Set<String> secretsBefore)
			throws JSONException {
		assertUnchanged(owner.sessionJwt(), key, before);
		assertThat(secretIds()).as("the secrets of the tenant after the refused change").isEqualTo(secretsBefore);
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

	/** The item name of each stored value of the connector. */
	private List<String> storedItems(String key) {
		return storedConnector(key).getList("values", Document.class).stream()
			.map(value -> value.getString("item"))
			.toList();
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

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	private String readSecret(String id) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, id)));
		return new String(value, StandardCharsets.UTF_8);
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

	/** Makes the connector {@code Desk Prod} of the owner with its invoker and the values, and gives its key. */
	private String make(Owner owner, Map<String, String> values) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", owner.invokerKey(), values).toString()));
	}

	private void replaceTheInvoker(Owner owner, String file) {
		MvcTestResult replace = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("connector-desk.xml", file));
		assertThat(InvokerRequests.keysOf(replace)).as("the invoker keys of the upload")
			.containsExactly(owner.invokerKey());
	}

	private static String invokerWithThePublicSecretItem() {
		String file = InvokerFiles.connectorExample();
		String changed = file.replace("<item name=\"$secret\" access=\"protected\"/>",
				"<item name=\"$secret\" access=\"public\"/>");
		assertThat(changed).as("the changed invoker file").isNotEqualTo(file);
		return changed;
	}

	/** The owner of the invoker gives the other OpenCelium user the access level on it, or removes it with none. */
	private MvcTestResult share(Owner invokerOwner, Owner user, String level) {
		return InvokerRequests.share(mvc, invokerOwner.sessionJwt(), invokerOwner.invokerKey(),
				InvokerRequests.shareBody(user.username(), level));
	}

	/**
	 * @param namesAndTexts pairs of an item name and its text; {@code null} for a JSON {@code null}
	 * @return the body {@code {"values": {...}}} of a change, which a test can add a field to
	 */
	private static ObjectNode valuesBody(String... namesAndTexts) {
		ObjectNode body = JSON.createObjectNode();
		ObjectNode values = body.putObject("values");
		for (int i = 0; i < namesAndTexts.length; i += 2) {
			if (namesAndTexts[i + 1] == null) {
				values.putNull(namesAndTexts[i]);
			}
			else {
				values.put(namesAndTexts[i], namesAndTexts[i + 1]);
			}
		}
		return body;
	}

	/**
	 * @param text the text of the item; {@code null} to remove the item from the values
	 * @return the read form with the value of the item; each other field and each other value stays as it is
	 */
	private static String withValue(String readForm, String item, String text) {
		ObjectNode changed = (ObjectNode) JSON.readTree(readForm);
		ObjectNode values = (ObjectNode) changed.get("values");
		if (text == null) {
			values.remove(item);
		}
		else {
			values.put(item, text);
		}
		return changed.toString();
	}

	/**
	 * @param json  a JSON object
	 * @param bytes the size of the body, at least the size of the JSON object in UTF-8
	 * @return the JSON object in UTF-8 with spaces after it, so that the body has exactly the number of bytes
	 */
	private static byte[] padded(String json, int bytes) {
		byte[] form = json.getBytes(StandardCharsets.UTF_8);
		assertThat(form.length).as("the size of the JSON object").isLessThanOrEqualTo(bytes);
		byte[] body = Arrays.copyOf(form, bytes);
		Arrays.fill(body, form.length, bytes, (byte) ' ');
		return body;
	}

	/** @return the IDs without the removed ones and with the added ones */
	private static Set<String> replaced(Set<String> ids, Set<String> removed, Set<String> added) {
		Set<String> result = new HashSet<>(ids);
		result.removeAll(removed);
		result.addAll(added);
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
	 * @param username   its username
	 * @param invokerKey the invoker key of its invoker of the connector tests
	 */
	private record Owner(LoggedInUser user, String username, String invokerKey) {

		String sessionJwt() {
			return user.sessionJwt();
		}

	}

}
