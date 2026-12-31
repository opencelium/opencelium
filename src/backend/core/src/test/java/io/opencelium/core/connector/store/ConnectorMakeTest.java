package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An OpenCelium user makes a connector with {@code POST /api/connectors} and an invoker with an access level for the
 * user. The response has the status code 201, the read form of the new connector with its connector key, and the
 * revision number 1 in the header {@code ETag}. The read form has the fields of the body, the defaults 30 seconds and
 * {@code true} for the fields that the body does not give or gives as {@code null}, {@code null} for no description,
 * the username of the owner, each value by item name with {@code ****} for a protected item, an empty list
 * {@code missing}, the address of the operation of the invoker in {@code addresses}, {@code test} with
 * {@code not-tested} and {@code null} in the other 5 fields, and {@code session} with the status {@code none} and
 * {@code null} as {@code expiresAt}. A public item without a value has the default value of the invoker without its
 * escapes, and core keeps each value as it is.
 * <p>
 * Core keeps a protected value only in the secret storage: 1 secret of the tenant for each value, and the connector
 * document holds the secret ID and no value. No response, no error and no log line holds a protected value. A make
 * with {@code tlsCertificateCheck} set to {@code false} writes 1 warning with the connector key, the connector name and
 * the username of the owner.
 * <p>
 * Core refuses a make and keeps no connector and no secret: 400 and {@code invalid-connector} for a body that breaks a
 * rule of the body table or a value rule, with 1 entry in {@code errors} for each field or item, and the field errors
 * and the item errors in 1 response; 404 and {@code invoker-not-found} with the invoker key in {@code keys} for an
 * unknown invoker key and for an invoker without an access level for the user, with the same response; 409 and
 * {@code connector-name-in-use} for a connector name of the owner, not case-sensitive, also when 2 makes run at the
 * same time. A refused make writes no warning. The connector name of another owner is permitted. An item name with a
 * {@code .} or a {@code $} is an item name like each other. A body of exactly 256 KB is permitted.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorMakeTest {

	private static final String CONNECTORS = "connectors";

	private static final String TENANT_SECRETS = "tenant_secrets";

	/** The limit of the body of a make: 256 KB. */
	private static final int LIMIT_BYTES = 256 * 1024;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorMakeTest.class, () -> dataDir);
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
	void makeGivesCreatedWithTheReadFormTheFirstEtagAndTheSenderAsOwnerWhenTheBodyIsValid() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(),
				Map.of("url", "https://desk.example.org", "apiKey", secretValue(), "team", "blue"));
		body.put("description", "The desk of the production.");
		body.put("timeoutSeconds", 45);
		body.put("tlsCertificateCheck", true);

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = ConnectorRequests.keyOf(make);
		assertThat(make).as("the make").hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(make.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		JSONAssert.assertEquals("""
				{
				  "key": "%s",
				  "name": "Desk Prod",
				  "description": "The desk of the production.",
				  "invoker": "%s",
				  "timeoutSeconds": 45,
				  "tlsCertificateCheck": true,
				  "proxy": { "mode": "inherit" },
				  "limits": null,
				  "owner": "%s",
				  "values": {
				    "url": "https://desk.example.org",
				    "apiKey": "****",
				    "team": "blue",
				    "label": "Desk {eu:1}",
				    "api.version": "v2"
				  },
				  "missing": [],
				  "addresses": ["https://desk.example.org:443"],
				  "test": {"status": "not-tested", "testedAt": null, "reason": null, "statusCode": null, "step": null,
				    "message": null},
				  "session": {"status": "none", "expiresAt": null}
				}
				""".formatted(key, owner.invokerKey(), owner.username()), LoginRequests.bodyOf(make),
				JSONCompareMode.STRICT);
		Document stored = storedConnector(key);
		assertThat(stored.getString("owner")).as("the stored owner").isEqualTo(owner.userId());
		assertThat(stored.get("acl")).as("the stored ACL entries").isEqualTo(List.of());
	}

	@Test
	void makeGivesNoDescriptionTheTimeLimitOf30SecondsAndTheCertificateCheckWhenTheBodyHasOnlyTheNecessaryFields() {
		Owner owner = anOwnerWithTheConnectorInvoker();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue())).toString());

		ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().hasPath("$.description");
		assertThat(make).bodyJson().extractingPath("$.description").as("the description").isNull();
		assertThat(make).bodyJson().extractingPath("$.timeoutSeconds").as("the time limit").isEqualTo(30);
		assertThat(make).bodyJson().extractingPath("$.tlsCertificateCheck").as("the TLS certificate check")
			.isEqualTo(true);
		assertThat(make).bodyJson().extractingPath("$.missing").as("the items without a value").asArray().isEmpty();
	}

	/** A JSON {@code null} in an optional field means that the body does not give the field. */
	@Test
	void makeGivesNoDescriptionTheTimeLimitOf30SecondsAndTheCertificateCheckWhenTheOptionalFieldsAreNull() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue()));
		body.putNull("description");
		body.putNull("timeoutSeconds");
		body.putNull("tlsCertificateCheck");

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().hasPath("$.description");
		assertThat(make).bodyJson().extractingPath("$.description").as("the description").isNull();
		assertThat(make).bodyJson().extractingPath("$.timeoutSeconds").as("the time limit").isEqualTo(30);
		assertThat(make).bodyJson().extractingPath("$.tlsCertificateCheck").as("the TLS certificate check")
			.isEqualTo(true);
	}

	/**
	 * The invoker gives {@code label} the default <code>Desk \{eu\:1}</code>, with 2 escapes. A later change of the
	 * invoker does not change the value of a connector, so the connector document holds the default.
	 */
	@Test
	void makeGivesTheInvokerDefaultWithoutItsEscapesWhenAPublicItemHasNoValue() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue())).toString());

		String key = ConnectorRequests.keyOf(make);
		JSONAssert.assertEquals("""
				{ "url": "https://desk.example.com", "apiKey": "****", "label": "Desk {eu:1}", "api.version": "v2" }
				""", valuesOf(make), JSONCompareMode.STRICT);
		assertThat(storedConnector(key).toJson()).as("the stored connector").contains("Desk {eu:1}")
			.contains("https://desk.example.com");
	}

	/** Core keeps a value as it is: no trim, and no change of a placeholder, a backslash or an escape. */
	@Test
	void makeKeepsEachValueAsItIsWhenTheValueHasBracesBackslashesAndSpaces() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String publicValue = " {url}/\\{team} \\:x ";
		String protectedValue = "{apiKey} \\{" + secretValue() + "}";
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk Prod", owner.invokerKey(), Map.of("team", publicValue, "apiKey", protectedValue))
			.toString());

		ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.values.team").as("the value of team").isEqualTo(publicValue);
		Set<String> newSecrets = newSecretIds(secretsBefore);
		assertThat(newSecrets).as("the new secrets").hasSize(1);
		assertThat(readSecret(newSecrets.iterator().next())).as("the kept protected value").isEqualTo(protectedValue);
	}

	/** The shortest and the longest connector name, the longest description, and the 2 limits of the time limit. */
	@Test
	void makeGivesCreatedWithTheFieldsWhenEachFieldIsAtALimitOfTheBodyTable() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String longName = "n".repeat(100);
		String longDescription = "d".repeat(1_000);
		ObjectNode longest = ConnectorRequests.body(longName, owner.invokerKey(), Map.of("apiKey", secretValue()));
		longest.put("description", longDescription);
		longest.put("timeoutSeconds", 300);
		ObjectNode shortest = ConnectorRequests.body("s", owner.invokerKey(), Map.of("apiKey", secretValue()));
		shortest.put("timeoutSeconds", 1);

		MvcTestResult longMake = ConnectorRequests.make(mvc, owner.sessionJwt(), longest.toString());
		MvcTestResult shortMake = ConnectorRequests.make(mvc, owner.sessionJwt(), shortest.toString());

		ConnectorRequests.keyOf(longMake);
		assertThat(longMake).bodyJson().extractingPath("$.name").isEqualTo(longName);
		assertThat(longMake).bodyJson().extractingPath("$.description").isEqualTo(longDescription);
		assertThat(longMake).bodyJson().extractingPath("$.timeoutSeconds").isEqualTo(300);
		ConnectorRequests.keyOf(shortMake);
		assertThat(shortMake).bodyJson().extractingPath("$.name").isEqualTo("s");
		assertThat(shortMake).bodyJson().extractingPath("$.timeoutSeconds").isEqualTo(1);
	}

	/**
	 * The body breaks 1 rule of the body table, and each of its values obeys the value rules, so the response has 1
	 * error only. A field {@code values} that is neither a JSON object nor {@code null} gives no value, and core names
	 * the field only: no required item gets an error for a missing value.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodyTableBreaks")
	void makeGivesInvalidConnectorNamingTheFieldAndKeepsNothingWhenAFieldBreaksARuleOfTheBodyTable(String form,
			String field, Consumer<ObjectNode> change, CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", apiKey));
		change.accept(body);
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-connector");
		List<String> fields = JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*].field");
		assertThat(fields).as("the fields that the errors name").containsExactly(field);
		List<Object> errors = JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*]");
		assertThat(errors).as("the errors").hasSize(1);
		assertKeptNothing(owner, secretsBefore);
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(apiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
	}

	static Stream<Arguments> bodyTableBreaks() {
		return Stream.of(
				arguments("no name", "name", change(body -> body.remove("name"))),
				arguments("a name that is null", "name", change(body -> body.putNull("name"))),
				arguments("an empty name", "name", change(body -> body.put("name", ""))),
				arguments("a name of 101 characters", "name", change(body -> body.put("name", "n".repeat(101)))),
				arguments("a name with a control character", "name", change(body -> body.put("name", "Desk\nProd"))),
				arguments("a name that is no text", "name", change(body -> body.put("name", 42))),
				arguments("a description of 1,001 characters", "description",
						change(body -> body.put("description", "d".repeat(1_001)))),
				arguments("no invoker", "invoker", change(body -> body.remove("invoker"))),
				arguments("an invoker key that is null", "invoker", change(body -> body.putNull("invoker"))),
				arguments("a time limit of 0 seconds", "timeoutSeconds",
						change(body -> body.put("timeoutSeconds", 0))),
				arguments("a time limit of 301 seconds", "timeoutSeconds",
						change(body -> body.put("timeoutSeconds", 301))),
				arguments("a time limit that is no whole number", "timeoutSeconds",
						change(body -> body.put("timeoutSeconds", 1.5))),
				arguments("a TLS certificate check that is no boolean", "tlsCertificateCheck",
						change(body -> body.put("tlsCertificateCheck", "maybe"))),
				arguments("values that are no JSON object", "values",
						change(body -> body.putArray("values").add("x"))));
	}

	/** The protected item {@code $secret} also has a {@code $} in its name. */
	@Test
	void makeKeepsEachProtectedValueOnlyInTheSecretStorageWhenTheBodyHasProtectedValues(CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		String secret = secretValue();
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", apiKey, "$secret", secret))
			.toString());

		String key = ConnectorRequests.keyOf(make);
		Set<String> newSecrets = newSecretIds(secretsBefore);
		assertThat(newSecrets).as("the new secrets, 1 for each protected value").hasSize(2);
		assertThat(newSecrets.stream().map(this::readSecret)).as("the values of the new secrets")
			.containsExactlyInAnyOrder(apiKey, secret);
		String stored = storedConnector(key).toJson();
		assertThat(stored).as("the stored connector").doesNotContain(apiKey).doesNotContain(secret);
		assertThat(newSecrets).as("the new secrets").allSatisfy(id -> assertThat(stored)
			.as("the stored connector with the secret ID").contains(id));
		assertThat(LoginRequests.bodyOf(make)).as("the response").doesNotContain(apiKey).doesNotContain(secret);
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey).doesNotContain(secret);
	}

	/**
	 * Each item breaks 1 rule: a mask as a protected value, a value for a private item, a name that is no item, an
	 * empty value, and a value that is no text, a number and a JSON {@code null}. The valid protected value of
	 * {@code $secret} gets no secret.
	 */
	@Test
	void makeGivesInvalidConnectorNamingEachItemAndKeepsNothingWhenItemsBreakTheValueRules(CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String secret = secretValue();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("url",
				"https://desk.example.org", "apiKey", "****", "authorization", "Bearer x", "region", "eu", "team", "",
				"$secret", secret));
		ObjectNode values = (ObjectNode) body.get("values");
		values.put("api.version", 2);
		values.putNull("label");
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-connector");
		List<String> items = JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*].item");
		assertThat(items).as("the items that the errors name")
			.containsExactlyInAnyOrder("apiKey", "authorization", "region", "team", "api.version", "label");
		assertKeptNothing(owner, secretsBefore);
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(secret);
		assertThat(output.getAll()).as("the log").doesNotContain(secret);
	}

	/** The field error and the item error come in 1 response, and the valid protected value gets no secret. */
	@Test
	void makeGivesInvalidConnectorNamingTheFieldAndTheItemWhenTheBodyBreaksABodyTableRuleAndAValueRule(
			CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String apiKey = secretValue();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(),
				Map.of("apiKey", apiKey, "region", "eu"));
		body.put("timeoutSeconds", 0);
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-connector");
		String response = LoginRequests.bodyOf(make);
		List<Object> errors = JsonPath.read(response, "$.errors");
		List<String> fields = JsonPath.read(response, "$.errors[*].field");
		List<String> items = JsonPath.read(response, "$.errors[*].item");
		assertThat(errors).as("the errors").hasSize(2);
		assertThat(fields).as("the fields that the errors name").containsExactly("timeoutSeconds");
		assertThat(items).as("the items that the errors name").containsExactly("region");
		assertKeptNothing(owner, secretsBefore);
		assertThat(response).as("the error response").doesNotContain(apiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
	}

	/** The field {@code values} is optional, and the required public item {@code url} has a default. */
	@Test
	void makeGivesInvalidConnectorNamingTheRequiredItemWhenTheBodyHasNoValues() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of());
		body.remove("values");
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-connector");
		List<String> items = JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*].item");
		assertThat(items).as("the items that the errors name").containsExactly("apiKey");
		assertKeptNothing(owner, secretsBefore);
	}

	@Test
	void makeGivesInvokerNotFoundWithTheInvokerKeyAndKeepsNothingWhenTheInvokerKeyIsUnknown() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String unknownKey = "unknown" + UUID.randomUUID().toString().replace("-", "");
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", unknownKey, Map.of("apiKey", secretValue())).toString());

		LoginRequests.assertProblem(make, HttpStatus.NOT_FOUND, "invoker-not-found");
		List<String> keys = JsonPath.read(LoginRequests.bodyOf(make), "$.keys");
		assertThat(keys).as("the invoker keys of the response").containsExactly(unknownKey);
		assertKeptNothing(owner, secretsBefore);
	}

	/** The response does not show that the invoker of the other OpenCelium user exists. */
	@Test
	void makeGivesTheResponseOfAnUnknownInvokerKeyWhenTheSenderHasNoAccessLevelOnTheInvoker() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner other = anOwnerWithTheConnectorInvoker();
		String unknownKey = "unknown" + UUID.randomUUID().toString().replace("-", "");
		Set<String> secretsBefore = secretIds();

		MvcTestResult foreign = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", other.invokerKey(), Map.of("apiKey", secretValue())).toString());
		MvcTestResult unknown = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", unknownKey, Map.of("apiKey", secretValue())).toString());

		LoginRequests.assertProblem(foreign, HttpStatus.NOT_FOUND, "invoker-not-found");
		List<String> keys = JsonPath.read(LoginRequests.bodyOf(foreign), "$.keys");
		assertThat(keys).as("the invoker keys of the response").containsExactly(other.invokerKey());
		JSONAssert.assertEquals(LoginRequests.bodyOf(unknown).replace(unknownKey, "KEY"),
				LoginRequests.bodyOf(foreign).replace(other.invokerKey(), "KEY"), JSONCompareMode.STRICT);
		assertKeptNothing(owner, secretsBefore);
	}

	/** The access level {@code view} on the invoker of another OpenCelium user is sufficient. */
	@Test
	void makeGivesCreatedWithTheSenderAsOwnerWhenTheInvokerOfAnotherOwnerIsSharedAtView() {
		Owner invokerOwner = anOwnerWithTheConnectorInvoker();
		Owner sender = anOwnerWithTheConnectorInvoker();
		assertThat(InvokerRequests.share(mvc, invokerOwner.sessionJwt(), invokerOwner.invokerKey(),
				InvokerRequests.shareBody(sender.username(), "view"))).as("the share of the invoker").hasStatusOk();

		MvcTestResult make = ConnectorRequests.make(mvc, sender.sessionJwt(), ConnectorRequests
			.body("Desk Prod", invokerOwner.invokerKey(), Map.of("apiKey", secretValue()))
			.toString());

		ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.invoker").isEqualTo(invokerOwner.invokerKey());
		assertThat(make).bodyJson().extractingPath("$.owner").isEqualTo(sender.username());
	}

	@Test
	void makeGivesConnectorNameInUseAndKeepsNoNewSecretWhenTheOwnerHasTheNameAlsoInOtherCase(CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
		Set<String> secretsBefore = secretIds();

		for (String name : List.of("Desk Prod", "DESK PROD", "desk prod")) {
			String apiKey = secretValue();
			MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
					ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", apiKey)).toString());

			LoginRequests.assertProblem(make, HttpStatus.CONFLICT, "connector-name-in-use");
			assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(apiKey);
			assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
		}
		assertThat(newSecretIds(secretsBefore)).as("the new secrets").isEmpty();
		assertThat(connectorsOf(owner)).as("the connectors of the owner").isEqualTo(1);
	}

	@Test
	void makeGivesCreatedWithTheSameNameWhenOnlyAConnectorOfAnotherOwnerHasTheName() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		Owner other = anOwnerWithTheConnectorInvoker();
		ConnectorRequests.keyOf(ConnectorRequests.make(mvc, other.sessionJwt(),
				ConnectorRequests.body("Desk Prod", other.invokerKey(), Map.of("apiKey", secretValue())).toString()));

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue())).toString());

		ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.name").isEqualTo("Desk Prod");
	}

	/** The database keeps the connector names unique, so no check before the insert can let 2 connectors through. */
	@Test
	void makeKeepsOneConnectorAndOneSecretWhenTwoMakesWithTheSameNameRunAtTheSameTime() throws Exception {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String body = ConnectorRequests.body("Desk Race", owner.invokerKey(), Map.of("apiKey", secretValue()))
			.toString();
		Set<String> secretsBefore = secretIds();

		List<MvcTestResult> results = new ArrayList<>();
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			CyclicBarrier together = new CyclicBarrier(2);
			List<Future<MvcTestResult>> makes = List.of(threads.submit(makeAtTheSameTime(together, owner, body)),
					threads.submit(makeAtTheSameTime(together, owner, body)));
			for (Future<MvcTestResult> make : makes) {
				results.add(make.get(60, TimeUnit.SECONDS));
			}
		}

		assertThat(results).as("the status codes of the 2 makes")
			.extracting(result -> result.getResponse().getStatus())
			.containsExactlyInAnyOrder(HttpStatus.CREATED.value(), HttpStatus.CONFLICT.value());
		for (MvcTestResult result : results) {
			if (result.getResponse().getStatus() == HttpStatus.CONFLICT.value()) {
				LoginRequests.assertProblem(result, HttpStatus.CONFLICT, "connector-name-in-use");
			}
		}
		assertThat(newSecretIds(secretsBefore)).as("the new secrets").hasSize(1);
		assertThat(connectorsOf(owner)).as("the connectors of the owner").isEqualTo(1);
	}

	@Test
	void makeWritesOneWarningWithTheConnectorKeyTheNameAndTheUsernameWhenTheTlsCertificateCheckIsOff(
			CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String name = "Desk " + InvokerFiles.marker();
		String apiKey = secretValue();
		ObjectNode body = ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", apiKey));
		body.put("tlsCertificateCheck", false);

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.tlsCertificateCheck").isEqualTo(false);
		List<String> warnings = output.getAll().lines()
			.filter(line -> line.contains(key) && line.contains(" WARN "))
			.toList();
		assertThat(warnings).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line).contains(name).contains(owner.username()).containsIgnoringCase("TLS"));
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
	}

	/**
	 * A bidi control in a log line can show its text in reverse order, and a quote in the name can end the quotes of the
	 * name early and add a false owner to the line. A connector name can hold both. The warning puts the name in quotes
	 * and shows {@code ?} in place of each of them, and the connector keeps the name as it is.
	 */
	@Test
	void makeWritesTheWarningWithoutTheBidiControlOrTheQuoteWhenTheConnectorNameHasThem(CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String marker = InvokerFiles.marker();
		String name = "Desk \u202E\"" + marker;
		ObjectNode body = ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", secretValue()));
		body.put("tlsCertificateCheck", false);

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = ConnectorRequests.keyOf(make);
		assertThat(make).bodyJson().extractingPath("$.name").isEqualTo(name);
		List<String> warnings = output.getAll().lines()
			.filter(line -> line.contains(key) && line.contains(" WARN "))
			.toList();
		assertThat(warnings).as("the warnings with the connector key").singleElement()
			.satisfies(line -> assertThat(line).contains("\"Desk ??" + marker + "\"").doesNotContain("\u202E"));
	}

	/** The second make with the name is refused at the insert, after the write of its secret. */
	@Test
	void makeWritesNoTlsWarningWhenCoreRefusesAMakeWithTheTlsCertificateCheckOff(CapturedOutput output) {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String name = "Desk " + InvokerFiles.marker();
		ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", secretValue())).toString()));
		ObjectNode body = ConnectorRequests.body(name, owner.invokerKey(), Map.of("apiKey", secretValue()));
		body.put("tlsCertificateCheck", false);

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.CONFLICT, "connector-name-in-use");
		assertThat(output.getAll().lines().filter(line -> line.contains(name) && line.contains(" WARN ")))
			.as("the warnings with the connector name")
			.isEmpty();
	}

	/** An item name is a value in the connector document, and never the name of a field. */
	@Test
	void makeKeepsEachValueWhenTheItemNameHasADotOrADollarSign() throws JSONException {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String secret = secretValue();

		ObjectNode body = ConnectorRequests.body("Desk Prod", owner.invokerKey(),
				Map.of("apiKey", secretValue(), "api.version", "v3", "$secret", secret));

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		String key = ConnectorRequests.keyOf(make);
		JSONAssert.assertEquals("""
				{ "url": "https://desk.example.com", "apiKey": "****", "label": "Desk {eu:1}", "api.version": "v3",
				  "$secret": "****" }
				""", valuesOf(make), JSONCompareMode.STRICT);
		String stored = storedConnector(key).toJson();
		assertThat(stored).as("the stored connector").contains("api.version").contains("v3").contains("$secret")
			.doesNotContain(secret);
	}

	/** The spaces after the JSON object are a part of the body. */
	@Test
	void makeGivesCreatedWhenTheBodyHasExactlyTheLimitOf256Kb() {
		Owner owner = anOwnerWithTheConnectorInvoker();
		String body = ConnectorRequests.body("Desk Prod", owner.invokerKey(), Map.of("apiKey", secretValue()))
			.toString();

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), padded(body, LIMIT_BYTES));

		ConnectorRequests.keyOf(make);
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

	private Callable<MvcTestResult> makeAtTheSameTime(CyclicBarrier together, Owner owner, String body) {
		return () -> {
			together.await(30, TimeUnit.SECONDS);
			return ConnectorRequests.make(mvc, owner.sessionJwt(), body);
		};
	}

	/** No connector of the owner, and no secret that was not there before the request. */
	private void assertKeptNothing(Owner owner, Set<String> secretsBefore) {
		assertThat(connectorsOf(owner)).as("the connectors of the owner").isZero();
		assertThat(newSecretIds(secretsBefore)).as("the new secrets").isEmpty();
	}

	private long connectorsOf(Owner owner) {
		return mongo.getCollection(CONNECTORS).countDocuments(new Document("owner", owner.userId()));
	}

	/** The connector document, as the test MongoDB client reads it: the connector key is the document ID. */
	private Document storedConnector(String key) {
		Document stored = mongo.getCollection(CONNECTORS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored connector %s", key).isNotNull();
		return stored;
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	private Set<String> newSecretIds(Set<String> before) {
		Set<String> ids = secretIds();
		ids.removeAll(before);
		return ids;
	}

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	private String readSecret(String id) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, id)));
		return new String(value, StandardCharsets.UTF_8);
	}

	/** The field {@code values} of the body of a make, as a JSON object. */
	private static String valuesOf(MvcTestResult make) {
		assertThat(make).bodyJson().hasPath("$.values");
		return JSON.readTree(LoginRequests.bodyOf(make)).get("values").toString();
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	private static Consumer<ObjectNode> change(Consumer<ObjectNode> change) {
		return change;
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

		String userId() {
			return user.userId();
		}

	}

}
