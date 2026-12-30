package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import com.jayway.jsonpath.JsonPath;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the global variables for a full-application test with MockMvc: the make, the read, the list, the
 * change and the delete of a global variable, the read and the change of its ACL entries, the body of a make of a
 * global variable, of a secret global variable and of one with a workflow limit, which a test changes field by field, a
 * long host for an address, a new global variable for a test of another feature, the key of a make that core kept, the
 * workflow limit in a response, the check of a response that refuses a request because a workflow or a connector uses
 * the global variable, a change with a new text, also with {@code acceptAddresses}, the check of the connectors that
 * wait after it, and the value in a response with each digit of a number.
 */
public final class GlobalVariableRequests {

	public static final String PATH = "/api/global-variables";

	/** The collection with 1 tenant document for each global variable. */
	public static final String COLLECTION = "global_variables";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
		.build();

	private GlobalVariableRequests() {
	}

	/**
	 * A make of a global variable: a {@code POST} request to {@value #PATH} with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return make(mvc, sessionJwt, MediaType.APPLICATION_JSON, body);
	}

	/** A make as {@link #make(MockMvcTester, String, String)} sends it, with another media type. */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, MediaType mediaType, String body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).contentType(mediaType)
			.content(body.getBytes(StandardCharsets.UTF_8)).exchange();
	}

	/** A read of the global variable with the key, with the session JWT as the bearer token. */
	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A list of the global variables: a {@code GET} request to {@value #PATH} without a query, with the session JWT as
	 * the bearer token.
	 */
	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/** A list as {@link #list} sends it, with the query {@code all=true} of the tenant admin. */
	public static MvcTestResult listAll(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH + "?all=true").header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A change of the global variable with the key: a {@code PATCH} request with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String ifMatch, String body) {
		return change(mvc, sessionJwt, key, ifMatch, MediaType.APPLICATION_JSON, body);
	}

	/**
	 * A change as {@link #change(MockMvcTester, String, String, String, String)} sends it, with another media type.
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			MediaType mediaType, String body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.patch().uri(PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType)
			.content(body.getBytes(StandardCharsets.UTF_8));
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * A delete of the global variable with the key, with the session JWT as the bearer token and without the header
	 * {@code If-Match}.
	 */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A read of the owner and the ACL entries of the global variable with the key, with the session JWT as the bearer
	 * token.
	 */
	public static MvcTestResult readAccess(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A change of 1 ACL entry of the global variable with the key: a {@code PUT} request with the text as the JSON body,
	 * also a body that is not the form of a share, with the session JWT as the bearer token and without the header
	 * {@code If-Match}. The body of a share has the same form as for an invoker, for example
	 * {@link InvokerRequests#shareBody(String, String)}.
	 */
	public static MvcTestResult share(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return mvc.put().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * Gives 1 OpenCelium user the access level on the global variable, as its owner. Core must accept the change.
	 *
	 * @param owner the OpenCelium user who owns the global variable
	 * @param level the access level in lower case, or {@code none}, which removes the ACL entry
	 */
	public static void shareWith(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner, LoggedInUser user,
			String level, String key) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(share(mvc, owner.sessionJwt(), key, body)).as("the share of the global variable").hasStatusOk();
	}

	/**
	 * The body of a make with the necessary fields. A test adds, changes or removes a field before it sends the body
	 * with {@code toString()}.
	 *
	 * @param valueJson the JSON text of the value, for example {@code "Support"} with the quotes
	 */
	public static ObjectNode body(String name, String valueJson) {
		ObjectNode body = JSON.createObjectNode();
		body.put("name", name);
		body.set("value", json(valueJson));
		return body;
	}

	/**
	 * The body of a make of a secret global variable with the necessary fields, which a test can change as the one of
	 * {@link #body}.
	 *
	 * @param value     the secret, a text without quotes
	 * @param addresses the addresses of the secret, for example {@code https://chat.example.com}
	 */
	public static ObjectNode secretBody(String name, String value, String... addresses) {
		ObjectNode body = JSON.createObjectNode();
		body.put("name", name);
		body.put("value", value);
		body.put("secret", true);
		ArrayNode list = body.putArray("addresses");
		for (String address : addresses) {
			list.add(address);
		}
		return body;
	}

	/**
	 * The body of a make of a global variable with a workflow limit, which a test can change as the one of {@link #body}.
	 *
	 * @param valueJson    the JSON text of the value
	 * @param workflowKeys the workflow keys of the workflow limit
	 */
	public static ObjectNode limitedBody(String name, String valueJson, String... workflowKeys) {
		ObjectNode body = body(name, valueJson);
		body.set("workflows", workflowLimit(workflowKeys));
		return body;
	}

	/** The body of a change that gives only a new workflow limit with these workflow keys. */
	public static String limitChange(String... workflowKeys) {
		return JSON.createObjectNode().set("workflows", workflowLimit(workflowKeys)).toString();
	}

	private static ArrayNode workflowLimit(String... workflowKeys) {
		ArrayNode keys = JSON.createArrayNode();
		for (String key : workflowKeys) {
			keys.add(key);
		}
		return keys;
	}

	/** A JSON text as a tree that keeps each digit of a number, so that 1.5 and 1.50 are not equal. */
	public static JsonNode json(String text) {
		return JSON.readTree(text);
	}

	/** A name that no other test uses, with upper case and lower case: a name is unique in the tenant. */
	public static String aName() {
		return "Team-" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/**
	 * A host name in lower case for an address. Each label has 63 characters or less, so only its length can make it
	 * incorrect.
	 *
	 * @param length the number of characters, from 193 to 255
	 */
	public static String aHost(int length) {
		String threeLabels = ("a".repeat(63) + ".").repeat(3);
		return threeLabels + "b".repeat(length - threeLabels.length());
	}

	public static String makeWithANewName(MockMvcTester mvc, LoggedInUser owner, String valueJson) {
		String name = aName();
		keyOf(make(mvc, owner.sessionJwt(), body(name, valueJson).toString()));
		return name;
	}

	public static SecretVariable makeASecret(MockMvcTester mvc, LoggedInUser owner, String value,
			String... addresses) {
		String name = aName();
		return new SecretVariable(
				keyOf(make(mvc, owner.sessionJwt(), secretBody(name, value, addresses).toString())), name);
	}

	/** A change with the revision number that a read of the owner gives. Core must accept the change. */
	public static void change(MockMvcTester mvc, LoggedInUser owner, String key, String body) {
		changeWithTheStoredRevision(mvc, owner.sessionJwt(), key, body);
	}

	public static MvcTestResult changeText(MockMvcTester mvc, String sessionJwt, String key, String text) {
		return changeWithTheStoredRevision(mvc, sessionJwt, key,
				JSON.createObjectNode().put("value", text).toString());
	}

	public static MvcTestResult changeTextAndAcceptAddresses(MockMvcTester mvc, String sessionJwt, String key,
			String text) {
		return changeWithTheStoredRevision(mvc, sessionJwt, key, acceptingChange(text));
	}

	public static String acceptingChange(String text) {
		return JSON.createObjectNode().put("value", text).put("acceptAddresses", true).toString();
	}

	private static MvcTestResult changeWithTheStoredRevision(MockMvcTester mvc, String sessionJwt, String key,
			String body) {
		MvcTestResult read = read(mvc, sessionJwt, key);
		assertThat(read).as("the read of the global variable").hasStatusOk();
		MvcTestResult change = change(mvc, sessionJwt, key, read.getResponse().getHeader(HttpHeaders.ETAG), body);
		assertThat(change).as("the change of the global variable").hasStatusOk();
		return change;
	}

	/** The key in the body of a make that core kept: the status code is 201. */
	public static String keyOf(MvcTestResult make) {
		assertThat(make).as("the make of the global variable").hasStatus(HttpStatus.CREATED);
		String key = JsonPath.read(LoginRequests.bodyOf(make), "$.key");
		assertThat(key).as("the key of the global variable").isNotBlank();
		return key;
	}

	/**
	 * The workflow limit in the field {@code workflows} of a response, which must have the field.
	 *
	 * @return the workflow keys; {@code null} for a JSON {@code null}, which means each workflow
	 */
	public static List<String> workflowsOf(MvcTestResult response) {
		assertThat(response).bodyJson().as("the global variable").hasPath("$.workflows");
		return JsonPath.read(LoginRequests.bodyOf(response), "$.workflows");
	}

	/**
	 * The response refuses a delete or a change of a global variable in use: the status code 409, the code
	 * {@code global-variable-in-use}, exactly the given workflows in any order, each with only its key and its name, and
	 * the number of the other workflows and connectors together.
	 *
	 * @param namesByKey the workflow names of the workflows that the sender can read, by workflow key
	 * @param hidden     the number of the workflows and the connectors that the sender cannot read
	 */
	public static void assertInUse(MvcTestResult response, Map<String, String> namesByKey, int hidden) {
		LoginRequests.assertProblem(response, HttpStatus.CONFLICT, "global-variable-in-use");
		assertThat(response).bodyJson().as("the error response").hasPath("$.workflows").hasPath("$.hidden");
		String body = LoginRequests.bodyOf(response);
		assertThat(JsonPath.<List<Map<String, String>>>read(body, "$.workflows")).as("the workflows of the response")
			.containsExactlyInAnyOrderElementsOf(entriesOf(namesByKey));
		assertThat(JsonPath.<Integer>read(body, "$.hidden")).as("the field hidden").isEqualTo(hidden);
	}

	public static void assertInUse(MvcTestResult response, Map<String, String> workflowNamesByKey,
			Map<String, String> connectorNamesByKey, int hidden) {
		assertInUse(response, workflowNamesByKey, hidden);
		assertThat(response).bodyJson().as("the error response").hasPath("$.connectors");
		assertThat(JsonPath.<List<Map<String, String>>>read(LoginRequests.bodyOf(response), "$.connectors"))
			.as("the connectors of the response")
			.containsExactlyInAnyOrderElementsOf(entriesOf(connectorNamesByKey));
	}

	/** {@code hidden} is the number of the connectors that wait and that the sender cannot read. */
	public static void assertWaiting(MvcTestResult change, Map<String, String> namesByKey, int hidden) {
		assertThat(change).as("the change of the global variable").hasStatusOk();
		assertThat(change).bodyJson().as("the response").hasPath("$.waiting");
		Map<String, Object> waiting = JsonPath.read(LoginRequests.bodyOf(change), "$.waiting");
		assertThat(waiting).as("the field waiting")
			.containsOnlyKeys("connectors", "hidden")
			.containsEntry("hidden", hidden);
		assertThat(JsonPath.<List<Map<String, String>>>read(LoginRequests.bodyOf(change), "$.waiting.connectors"))
			.as("the connectors that wait")
			.containsExactlyInAnyOrderElementsOf(entriesOf(namesByKey));
	}

	private static List<Map<String, String>> entriesOf(Map<String, String> namesByKey) {
		return namesByKey.entrySet()
			.stream()
			.map(entry -> Map.of("key", entry.getKey(), "name", entry.getValue()))
			.toList();
	}

	/** The field {@code value} of a response, which must have the field, also for a JSON {@code null}. */
	public static JsonNode valueOf(MvcTestResult response) {
		JsonNode body = json(LoginRequests.bodyOf(response));
		assertThat(body.has("value")).as("the response has the field value").isTrue();
		return body.get("value");
	}

	/** A secret global variable in the database. */
	public record SecretVariable(String key, String name) {

		public String reference() {
			return "{#global." + name + "}";
		}

	}

}
