package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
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
 * make and the read of a workflow, the workflow key of a make that core kept, and the fields of a body.
 */
public final class WorkflowRequests {

	public static final String PATH = "/api/workflows";

	public static final String CHECK_PATH = PATH + "/check";

	/** Keeps each digit of a number: 1.50 and 1.5 are 2 different values. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() {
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

}
