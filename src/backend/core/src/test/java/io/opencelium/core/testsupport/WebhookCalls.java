package io.opencelium.core.testsupport;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import static org.assertj.core.api.Assertions.assertThat;

/// The test starts the application with a random port and with [HttpCalls#SERVER_ADDRESS] as `server.address`. The
/// text of an [HttpResponse] has the link with the access key, so an assertion must never get the response itself.
public record WebhookCalls(int port) {

	public static final String ACCESS_KEY_HEADER = "X-Webhook-Access-Key";

	public static final String NAME = "Ticket system";

	private static final Duration LONGEST_CALL = Duration.ofSeconds(10);

	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	public static Webhook make(MockMvcTester mvc, String sessionJwt, String workflowKey, String callForm) {
		return make(mvc, sessionJwt, workflowKey, true, callForm);
	}

	public static Webhook make(MockMvcTester mvc, String sessionJwt, String workflowKey, boolean enabled,
			String callForm) {
		var make = WebhookRequests.make(mvc, sessionJwt,
				WebhookRequests.makeBody(workflowKey, NAME, enabled, callForm));
		return new Webhook(WebhookRequests.keyOf(make), WebhookRequests.accessKeyOf(make));
	}

	public HttpResponse<String> withTheHeader(Webhook webhook) throws IOException, InterruptedException {
		return send("POST", webhook.callPath(), Map.of(ACCESS_KEY_HEADER, webhook.accessKey()), "");
	}

	public HttpResponse<String> withTheLink(String method, Webhook webhook) throws IOException, InterruptedException {
		return send(method, webhook.link(), Map.of(), "");
	}

	public HttpResponse<String> send(String method, String path, Map<String, String> headers, String body)
			throws IOException, InterruptedException {
		HttpRequest.Builder request = HttpRequest
			.newBuilder(URI.create("http://" + HttpCalls.SERVER_ADDRESS + ":" + port + path))
			.timeout(LONGEST_CALL)
			.method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
					: HttpRequest.BodyPublishers.ofString(body));
		headers.forEach(request::header);
		return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	public static String runOf(HttpResponse<String> call) {
		assertThat(call.statusCode()).as("the status code of the call").isEqualTo(200);
		assertThat(mediaTypeOf(call).isCompatibleWith(MediaType.APPLICATION_JSON)).as("the call gives JSON").isTrue();
		Map<String, Object> fields = WorkflowRequests.fieldsOf(call.body());
		assertThat(fields).as("the fields of the call").containsOnlyKeys("run");
		assertThat(fields.get("run")).as("the run ID").isInstanceOf(String.class);
		assertThat((String) fields.get("run")).as("the run ID").isNotBlank();
		return (String) fields.get("run");
	}

	public static void assertProblem(HttpResponse<String> call, int status, String code) {
		assertThat(codeOfTheProblem(call, status)).as("the error code of the call").isEqualTo(code);
	}

	public static Object codeOfTheProblem(HttpResponse<String> call, int status) {
		assertThat(call.statusCode()).as("the status code of the call").isEqualTo(status);
		assertThat(mediaTypeOf(call).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.as("the call gives a problem detail").isTrue();
		Map<String, Object> fields = WorkflowRequests.fieldsOf(call.body());
		assertThat(String.valueOf(fields.get("status"))).as("the status in the body").isEqualTo(String.valueOf(status));
		return fields.get("code");
	}

	public static void assertShowsNoAccessKey(HttpResponse<String> call, Webhook webhook) {
		boolean shown = call.body().contains(webhook.accessKey())
				|| call.headers().map().toString().contains(webhook.accessKey());
		assertThat(shown).as("the access key in the response").isFalse();
	}

	private static MediaType mediaTypeOf(HttpResponse<String> call) {
		return MediaType.parseMediaType(call.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("none/none"));
	}

	public record Webhook(String key, String accessKey) {

		public String callPath() {
			return WebhookRequests.PATH + "/" + key + "/call";
		}

		public String link() {
			return callPath() + "/" + accessKey;
		}

		/// Without the access key: a failed assertion shows the text of a record.
		@Override
		public String toString() {
			return "Webhook[key=" + key + ", accessKey=****]";
		}

	}

}
