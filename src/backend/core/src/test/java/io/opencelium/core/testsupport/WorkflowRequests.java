package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the workflows for a full-application test with MockMvc: the check of a workflow without a save, the
 * make, the read, the 2 changes and the delete of a workflow, the read and the change of its ACL entries, the list of
 * the workflows, the workflow key of a make that core kept, the fields of a body, and the entries of a list.
 */
public final class WorkflowRequests {

	public static final String PATH = "/api/workflows";

	public static final String CHECK_PATH = PATH + "/check";

	/** The media type of a JSON Patch (RFC 6902). */
	public static final String JSON_PATCH = "application/json-patch+json";

	/** Keeps each digit of a number: 1.50 and 1.5 are 2 different values. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() {
	};

	private static final TypeReference<List<Map<String, Object>>> ENTRIES = new TypeReference<>() {
	};

	private WorkflowRequests() {
	}

	/**
	 * A check of a workflow: a {@code POST} request to {@value #CHECK_PATH} with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult check(MockMvcTester mvc, String sessionJwt, String body) {
		return check(mvc, sessionJwt, body.getBytes(StandardCharsets.UTF_8));
	}

	/** A check of a workflow as {@link #check(MockMvcTester, String, String)} sends it, with the body as bytes. */
	public static MvcTestResult check(MockMvcTester mvc, String sessionJwt, byte[] body) {
		return mvc.post().uri(CHECK_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/**
	 * A make of a workflow: a {@code POST} request to {@value #PATH} with the text as the body, the media type
	 * {@code application/json}, and the session JWT as the bearer token.
	 */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return make(mvc, sessionJwt, body.getBytes(StandardCharsets.UTF_8));
	}

	/** A make of a workflow as {@link #make(MockMvcTester, String, String)} sends it, with the body as bytes. */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, byte[] body) {
		return make(mvc, sessionJwt, MediaType.APPLICATION_JSON_VALUE, body);
	}

	/** A make of a workflow with the text as the header {@code Content-Type}, also a media type that is not JSON. */
	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String mediaType, byte[] body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType).content(body).exchange();
	}

	/** A read of the workflow with the workflow key, with the session JWT as the bearer token. */
	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A change of the full workflow with the workflow key: a {@code PUT} request with the text as the body, the media
	 * type {@code application/json}, and the session JWT as the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, for example {@code "1"} with the quotes; {@code null}
	 *                for a request without the header
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String ifMatch, String body) {
		return change(mvc, sessionJwt, key, ifMatch, MediaType.APPLICATION_JSON_VALUE,
				body.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * A change of the full workflow as {@link #change(MockMvcTester, String, String, String, String)} sends it, with the
	 * text as the header {@code Content-Type}, also a media type that is not JSON, and the body as bytes.
	 */
	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			String mediaType, byte[] body) {
		return send(mvc.put(), sessionJwt, key, ifMatch, mediaType, body);
	}

	/**
	 * A change of some parts of the workflow with the workflow key: a {@code PATCH} request with the JSON Patch as the
	 * body, the media type {@value #JSON_PATCH}, and the session JWT as the bearer token.
	 *
	 * @param ifMatch the value of the header {@code If-Match}, as for
	 *                {@link #change(MockMvcTester, String, String, String, String)}
	 */
	public static MvcTestResult patch(MockMvcTester mvc, String sessionJwt, String key, String ifMatch, String patch) {
		return patch(mvc, sessionJwt, key, ifMatch, JSON_PATCH, patch.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * A change of some parts as {@link #patch(MockMvcTester, String, String, String, String)} sends it, with the text as
	 * the header {@code Content-Type}, also another media type, and the body as bytes.
	 */
	public static MvcTestResult patch(MockMvcTester mvc, String sessionJwt, String key, String ifMatch,
			String mediaType, byte[] body) {
		return send(mvc.patch(), sessionJwt, key, ifMatch, mediaType, body);
	}

	private static MvcTestResult send(MockMvcTester.MockMvcRequestBuilder method, String sessionJwt, String key,
			String ifMatch, String mediaType, byte[] body) {
		MockMvcTester.MockMvcRequestBuilder request = method.uri(PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.header(HttpHeaders.CONTENT_TYPE, mediaType)
			.content(body);
		if (ifMatch != null) {
			request.header(HttpHeaders.IF_MATCH, ifMatch);
		}
		return request.exchange();
	}

	/** The list of the workflows of the sender, with the session JWT as the bearer token. */
	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/** The list of each workflow of the tenant: {@link #list} with the query {@code all=true}. */
	public static MvcTestResult listAll(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH + "?all=true").header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * A delete of the workflow with the workflow key, with the session JWT as the bearer token and without the header
	 * {@code If-Match}.
	 */
	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A read of the owner and the ACL entries of the workflow with the workflow key, with the session JWT as the bearer
	 * token.
	 */
	public static MvcTestResult readAccess(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/**
	 * A change of 1 ACL entry of the workflow with the workflow key: a {@code PUT} request with the text as the JSON body,
	 * also a body that is not the form of a share, with the session JWT as the bearer token and without the header
	 * {@code If-Match}. The body of a share has the same form as for an invoker, for example
	 * {@link InvokerRequests#shareBody(String, String)}.
	 */
	public static MvcTestResult share(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return mvc.put().uri(PATH + "/{key}/access", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	/** The workflow key in the body of a make that core kept: the status code is 201. */
	public static String keyOf(MvcTestResult make) {
		assertThat(make).as("the make of the workflow").hasStatus(HttpStatus.CREATED);
		assertThat(fieldsOf(make).get("key")).as("the workflow key of the make").isInstanceOf(String.class);
		String key = (String) fieldsOf(make).get("key");
		assertThat(key).as("the workflow key of the make").isNotBlank();
		return key;
	}

	/** The fields of the body of a response, which is a JSON object, as {@link #fieldsOf(String)} gives them. */
	public static Map<String, Object> fieldsOf(MvcTestResult response) {
		return fieldsOf(LoginRequests.bodyOf(response));
	}

	/**
	 * The fields of a JSON object, so that a test compares a sent workflow with a workflow of a response. 2 numbers are
	 * equal only when they have the same digits, and the order of the keys has no effect.
	 */
	public static Map<String, Object> fieldsOf(String json) {
		return JSON.readValue(json, FIELDS);
	}

	/**
	 * The fields of each entry of a list, in the order of the list. The list must have the status code 200 and the media
	 * type {@code application/json}, and its body must be a JSON array of objects.
	 */
	public static List<Map<String, Object>> entriesOf(MvcTestResult list) {
		assertThat(list).as("the list of the workflows").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(list).bodyJson().as("the list of the workflows").extractingPath("$").asArray();
		return JSON.readValue(LoginRequests.bodyOf(list), ENTRIES);
	}

}
