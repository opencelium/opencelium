package io.opencelium.core.testsupport;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

public final class WebhookRequests {

	public static final String PATH = "/api/webhooks";

	public static final String ALL_QUERY = "all=true";

	private static final String KEY = "key";

	private static final String ACCESS_KEY = "accessKey";

	private WebhookRequests() {
	}

	public static MvcTestResult make(MockMvcTester mvc, String sessionJwt, String body) {
		return mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.get().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static MvcTestResult change(MockMvcTester mvc, String sessionJwt, String key, String body) {
		return mvc.patch().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(MediaType.APPLICATION_JSON).content(body).exchange();
	}

	public static MvcTestResult delete(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.delete().uri(PATH + "/{key}", key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	public static MvcTestResult replaceTheAccessKey(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.post().uri(PATH + "/{key}/access-key", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static MvcTestResult list(MockMvcTester mvc, String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/// The query is without the `?`, and its values must need no URL escape.
	public static MvcTestResult listWithQuery(MockMvcTester mvc, String sessionJwt, String query) {
		return mvc.get().uri(PATH + "?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	public static String workflowQuery(String workflowKey) {
		return "workflow=" + workflowKey;
	}

	/// Without the optional fields. The 2 texts must need no JSON escape.
	public static String makeBody(String workflowKey, String name) {
		return "{\"workflow\": \"" + workflowKey + "\", \"name\": \"" + name + "\"}";
	}

	/// The 3 texts must need no JSON escape.
	public static String makeBody(String workflowKey, String name, boolean enabled, String callForm) {
		return "{\"workflow\": \"" + workflowKey + "\", \"name\": \"" + name + "\", \"enabled\": " + enabled
				+ ", \"callForm\": \"" + callForm + "\"}";
	}

	/// The first 3 texts must need no JSON escape. The parameters are the JSON value of the field `parameters`.
	public static String makeBodyWithParameters(String workflowKey, String name, String callForm, String parameters) {
		return "{\"workflow\": \"" + workflowKey + "\", \"name\": \"" + name + "\", \"callForm\": \"" + callForm
				+ "\", \"parameters\": " + parameters + "}";
	}

	public static String keyOf(MvcTestResult make) {
		return textOf(make, KEY);
	}

	public static String accessKeyOf(MvcTestResult make) {
		return textOf(make, ACCESS_KEY);
	}

	public static String newAccessKeyOf(MvcTestResult replacementOrChange) {
		return newTextOf(replacementOrChange, ACCESS_KEY);
	}

	static String newTextOf(MvcTestResult replacementOrChange, String field) {
		assertThat(replacementOrChange).as("the request that gives a new %s", field).hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return textIn(replacementOrChange, field);
	}

	static String textOf(MvcTestResult make, String field) {
		assertThat(make).as("the make of the webhook").hasStatus(HttpStatus.CREATED)
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return textIn(make, field);
	}

	/// A failure of the assertion shows no value: the body of the response has the access key.
	private static String textIn(MvcTestResult response, String field) {
		boolean isAText = WorkflowRequests.fieldsOf(response).get(field) instanceof String text && !text.isBlank();
		assertThat(isAText).as("the response has a text in the field %s", field).isTrue();
		return (String) WorkflowRequests.fieldsOf(response).get(field);
	}

	public static Map<String, @Nullable Object> withoutTheAccessKey(MvcTestResult make) {
		Map<String, @Nullable Object> fields = new HashMap<>(WorkflowRequests.fieldsOf(make));
		fields.remove(ACCESS_KEY);
		return fields;
	}

	public static Map<String, @Nullable Object> fieldsOf(MvcTestResult read) {
		assertThat(read).as("the read of the webhook").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return WorkflowRequests.fieldsOf(read);
	}

	public static List<Map<String, @Nullable Object>> entriesOf(MvcTestResult list) {
		assertThat(list).as("the list of the webhooks").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		return WorkflowRequests.entriesOf(list);
	}

	public static Map<String, @Nullable Object> refused(int count, @Nullable String lastAt, @Nullable String code) {
		return ScheduleRequests.skipped(count, lastAt, code);
	}

	public static Map<String, @Nullable Object> noRefusedCall() {
		return refused(0, null, null);
	}

	public static void assertNamesOnly(MvcTestResult response, String field, String problem) {
		assertThat(errorsOf(response)).as("errors").containsExactly(Map.of("field", field, "problem", problem));
	}

	public static List<String> incorrectFieldsOf(MvcTestResult response) {
		return errorsOf(response).stream().map(error -> error.get("field")).toList();
	}

	private static List<Map<String, String>> errorsOf(MvcTestResult response) {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-webhook");
		assertThat(response).bodyJson().hasPath("$.errors");
		return JsonPath.read(LoginRequests.bodyOf(response), "$.errors");
	}

}
