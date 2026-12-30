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

	/// A failure of the assertion shows no value: the body of a make has the access key.
	private static String textOf(MvcTestResult make, String field) {
		assertThat(make).as("the make of the webhook").hasStatus(HttpStatus.CREATED)
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		boolean isAText = WorkflowRequests.fieldsOf(make).get(field) instanceof String text && !text.isBlank();
		assertThat(isAText).as("the make has a text in the field %s", field).isTrue();
		return (String) WorkflowRequests.fieldsOf(make).get(field);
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

	public static void assertNamesOnly(MvcTestResult response, String field, String problem) {
		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-webhook");
		assertThat(response).bodyJson().hasPath("$.errors");
		assertThat(JsonPath.<List<Map<String, String>>>read(LoginRequests.bodyOf(response), "$.errors")).as("errors")
			.containsExactly(Map.of("field", field, "problem", problem));
	}

}
