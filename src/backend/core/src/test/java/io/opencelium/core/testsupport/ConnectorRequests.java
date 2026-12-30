package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the connectors for a test with MockMvc: the make, the read, the change of the fields and the change
 * of the values of a connector, the delete of 1 connector and of a list, the list of the connectors, also with a query
 * such as {@value #ALL_QUERY}, the read and the change of the ACL entries of a connector, the test of a connector, the
 * body of a make, which a test changes field by field, the field {@code proxy} of a body, the check of a response that
 * refuses an item, the accepted addresses of a response, the connector key of a make that core kept, and the steps of a
 * test of another feature: a new connector, 2 or more connectors of 1 invoker, and the share of several connectors.
 */
public final class ConnectorRequests {

	public static final String PATH = "/api/connectors";

	public static final String DELETE_PATH = PATH + "/delete";

	/** The query of the list of each connector of the tenant, for the tenant admin. */
	public static final String ALL_QUERY = "all=true";

	/** The media type of a JSON merge patch, which a change of the fields accepts besides JSON. */
	public static final MediaType MERGE_PATCH_JSON = MediaType.parseMediaType("application/merge-patch+json");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private ConnectorRequests() {
	}

	/**
	 * A make of a connector: a {@code POST} request to {@value #PATH} with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return make(mvc, sessionJwt, body.getBytes(StandardCharsets.UTF_8));
	}

	/** A make of a connector as {@link #make(MockMvcTester, String, String)} sends it, with the body as bytes. */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, byte[] body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/** A read of the connector with the connector key, with the session JWT as the bearer token. */
	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A change of the fields of the connector with the connector key: a {@code PATCH} request whose body has the media
	 * type {@code application/merge-patch+json}, with the session JWT as the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult changeFields(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			String body) {
		return changeFields(mvc, sessionJwt, key, ifMatch, MERGE_PATCH_JSON, body.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * A change of the fields as {@link #changeFields(MockMvcTester, String, String, String, String)} sends it, with the
	 * media type, also a media type that is not JSON, and the body as bytes.
	 */
	public static MvcTestResult changeFields(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			MediaType mediaType, byte[] body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.patch().uri(PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * A change of the values of the connector with the connector key: a {@code PATCH} request to its path
	 * {@code /values} whose body has the media type {@code application/merge-patch+json}, with the session JWT as the
	 * bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult changeValues(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			String body) {
		return changeValues(mvc, sessionJwt, key, ifMatch, MERGE_PATCH_JSON, body.getBytes(StandardCharsets.UTF_8));
	}

	/** A change of the values with the revision number that a read of the sender gives. */
	public static MvcTestResult changeValues(MockMvcTester mvc, LoggedInUser sender, String key, String body) {
		return changeValues(mvc, sender.sessionJwt(), key, etagOf(read(mvc, sender.sessionJwt(), key)), body);
	}

	public static String etagOf(MvcTestResult read) {
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read.getResponse().getHeader(HttpHeaders.ETAG);
	}

	/**
	 * A change of the values as {@link #changeValues(MockMvcTester, String, String, String, String)} sends it, with the
	 * media type and the body as bytes.
	 */
	public static MvcTestResult changeValues(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			MediaType mediaType, byte[] body) {
		MockMvcTester.MockMvcRequestBuilder request = mvc.patch().uri(PATH + "/{key}/values", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/**
	 * A delete of the connector with the connector key, with the session JWT as the bearer token and without the header
	 * {@code If-Match}.
	 */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A delete of the connectors with the connector keys, with the body {@code {"keys": [...]}} and the session JWT as
	 * the bearer token. The keys must need no JSON escape.
	 */
	public static MvcTestResult deleteList(MockMvcTester mvc, String sessionJwt, String... keys) {
		String body = Arrays.stream(keys).map(key -> "\"" + key + "\"")
			.collect(Collectors.joining(", ", "{\"keys\": [", "]}"));
		return deleteWithBody(mvc, sessionJwt, body);
	}

	/**
	 * A delete of a list: a {@code POST} request to {@value #DELETE_PATH} with the text as the body, also a body that
	 * is not the form of a delete, the media type {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult deleteWithBody(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(DELETE_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * A list of the connectors that the OpenCelium user can see: a {@code GET} request to {@value #PATH} with the
	 * session JWT as the bearer token.
	 */
	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A list of the connectors as {@link #list} sends it, with the query, for example {@value #ALL_QUERY}.
	 *
	 * @param query the query of the URL without the {@code ?}; the values must need no URL escape
	 */
	public static MvcTestResult listWithQuery(MockMvcTester mvc, String sessionJwt, String query) {
		return mvc.get().uri(PATH + "?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A read of the owner and the ACL entries of the connector with the connector key, with the session JWT as the
	 * bearer token.
	 */
	public static MvcTestResult readAccess(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A change of 1 ACL entry of the connector with the connector key: a {@code PUT} request with the text as the JSON
	 * body, also a body that is not the form of a share, with the session JWT as the bearer token and without the
	 * header {@code If-Match}. The body of a share has the same form as for an invoker, for example
	 * {@link InvokerRequests#shareBody(String, String)}.
	 */
	public static MvcTestResult share(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return mvc.put().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * A test of the connector with the connector key: a {@code POST} request to its path {@code /test} without a body
	 * and without the header {@code If-Match}, with the session JWT as the bearer token.
	 */
	public static MvcTestResult test(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.post().uri(PATH + "/{key}/test", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * The body of a make with the necessary fields and the values: the connector name, the invoker key, and 1 text for
	 * each item name. A test adds, changes or removes a field before it sends the body with {@code toString()}.
	 */
	public static ObjectNode body(String name, String invokerKey, Map<String, String> values) {
		ObjectNode body = JSON.createObjectNode();
		body.put("name", name);
		body.put("invoker", invokerKey);
		ObjectNode valueFields = body.putObject("values");
		values.forEach(valueFields::put);
		return body;
	}

	/**
	 * The JSON object of the field {@code proxy} of a make or of a change of the values, with each field that is not
	 * {@code null}. A test sets it into a body with {@code body.set("proxy", ...)}.
	 *
	 * @param mode     the text of the mode, for example {@code own}
	 * @param url      the proxy URL, or {@code null}
	 * @param username the proxy username, or {@code null}
	 * @param password the proxy password, or {@code null}; a test gives a random one, never a fixed text
	 */
	public static ObjectNode proxy(String mode, String url, String username, String password) {
		ObjectNode proxy = JSON.createObjectNode();
		proxy.put("mode", mode);
		if (url != null) {
			proxy.put("url", url);
		}
		if (username != null) {
			proxy.put("username", username);
		}
		if (password != null) {
			proxy.put("password", password);
		}
		return proxy;
	}

	/**
	 * Uploads {@link InvokerFiles#connectorExample()}, the invoker {@code Connector Desk}, for the OpenCelium user, who can
	 * have it 1 time.
	 *
	 * @return the invoker key, for {@link #makeFromTheConnectorDesk}
	 */
	public static String uploadTheConnectorDesk(MockMvcTester mvc, LoggedInUser user) {
		return InvokerChanges.upload(mvc, user, "connector-desk.xml", InvokerFiles.connectorExample());
	}

	/**
	 * Makes a connector of the OpenCelium user from the invoker {@code Connector Desk}, with a value for each required item:
	 * the protected {@code apiKey} gets a new value, and {@code url} has a default.
	 *
	 * @param invokerKey the invoker key of {@link #uploadTheConnectorDesk}
	 * @param name       the connector name, which the user can have 1 time
	 * @return the connector key
	 */
	public static String makeFromTheConnectorDesk(MockMvcTester mvc, LoggedInUser user, String invokerKey,
			String name) {
		return makeFromTheConnectorDesk(mvc, user, invokerKey, name, Map.of());
	}

	public static String makeFromTheConnectorDesk(MockMvcTester mvc, LoggedInUser user, String invokerKey, String name,
			Map<String, String> values) {
		ObjectNode body = body(name, invokerKey, values);
		((ObjectNode) body.get("values")).put("apiKey", "Key-" + UUID.randomUUID());
		return keyOf(make(mvc, user.sessionJwt(), body.toString()));
	}

	/**
	 * Gives 1 OpenCelium user the access level on each of the connectors, as their owner. Core must accept each change.
	 *
	 * @param owner the OpenCelium user who owns the connectors
	 * @param level the access level in lower case, or {@code none}, which removes the ACL entry
	 */
	public static void shareEach(MockMvcTester mvc, MongoTemplate mongo, LoggedInUser owner, LoggedInUser user,
			String level, String... connectorKeys) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		for (String key : connectorKeys) {
			assertThat(share(mvc, owner.sessionJwt(), key, body)).as("the share of the connector").hasStatusOk();
		}
	}

	/**
	 * Uploads {@link InvokerFiles#connectorExample()} for the OpenCelium user and makes a connector of the user from
	 * it, for a test that only needs a connector. A user can have the invoker and the connector 1 time.
	 *
	 * @return the connector key
	 */
	public static String makeWithANewInvoker(MockMvcTester mvc, LoggedInUser user) {
		return makeFromTheConnectorDesk(mvc, user, uploadTheConnectorDesk(mvc, user), "Desk Prod");
	}

	public static void assertRefusesOnlyTheItems(MvcTestResult response, String problem, String... items) {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-connector");
		List<Map<String, String>> errors = JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
		assertThat(errors).as("the errors of the response")
			.allSatisfy(error -> assertThat(error).containsOnlyKeys("item", "problem"))
			.allSatisfy(error -> assertThat(error).containsEntry("problem", problem))
			.extracting(error -> error.get("item"))
			.containsExactlyInAnyOrder(items);
	}

	public static Map<String, String> problemsByItemOf(MvcTestResult response) {
		List<Map<String, String>> errors = JsonPath.read(LoginRequests.bodyOf(response), "$.errors[?(@.item)]");
		return errors.stream().collect(Collectors.toMap(error -> error.get("item"), error -> error.get("problem")));
	}

	public static List<String> addressesOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.addresses");
	}

	/** The connector key in the body of a make that core kept: the status code is 201. */
	public static String keyOf(MvcTestResult make) {
		assertThat(make).as("the make of the connector").hasStatus(HttpStatus.CREATED);
		String key = JsonPath.read(LoginRequests.bodyOf(make), "$.key");
		assertThat(key).as("the connector key of the make").isNotBlank();
		return key;
	}

}
