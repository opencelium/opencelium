package io.opencelium.core.testsupport;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.fixture.SignedBody;

import static org.assertj.core.api.Assertions.assertThat;

/// The test starts the application with a random port and with [HttpCalls#SERVER_ADDRESS] as `server.address`. The
/// text of an [HttpResponse] has the link with the access key, so an assertion must never get the response itself.
public record WebhookCalls(int port) {

	public static final String ACCESS_KEY_HEADER = "X-Webhook-Access-Key";

	public static final String NAME = "Ticket system";

	private static final Duration LONGEST_CALL = Duration.ofSeconds(10);

	/// Longer than the time in which a call without the database gets its error.
	private static final Duration LONGEST_RAW_CALL = Duration.ofSeconds(60);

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

	/// The parameters are the JSON value of the field `parameters`.
	public static Webhook makeWithParameters(MockMvcTester mvc, String sessionJwt, String workflowKey, String callForm,
			String parameters) {
		var make = WebhookRequests.make(mvc, sessionJwt,
				WebhookRequests.makeBodyWithParameters(workflowKey, NAME, callForm, parameters));
		return new Webhook(WebhookRequests.keyOf(make), WebhookRequests.accessKeyOf(make));
	}

	public HttpResponse<String> withTheHeader(Webhook webhook) throws IOException, InterruptedException {
		return send("POST", webhook.callPath(), Map.of(ACCESS_KEY_HEADER, webhook.accessKey()), "");
	}

	/// So that a test sends several calls at the same moment.
	public CompletableFuture<HttpResponse<String>> sendWithTheHeader(Webhook webhook) {
		return HTTP.sendAsync(
				requestOf("POST", webhook.callPath(), Map.of(ACCESS_KEY_HEADER, webhook.accessKey()),
						HttpRequest.BodyPublishers.noBody()),
				HttpResponse.BodyHandlers.ofString());
	}

	public HttpResponse<String> withTheLink(String method, Webhook webhook) throws IOException, InterruptedException {
		return send(method, webhook.link(), Map.of(), "");
	}

	/// A header whose name occurs in 2 forms of its letters goes out 2 times.
	public HttpResponse<String> signed(String webhookKey, Map<String, String> headers, SignedBody body)
			throws IOException, InterruptedException {
		Map<String, String> all = new HashMap<>(headers);
		if (body.mediaType() != null) {
			all.put(HttpHeaders.CONTENT_TYPE, body.mediaType());
		}
		return send("POST", callPathOf(webhookKey), all, body == SignedBody.EMPTY ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofByteArray(body.bytes()));
	}

	public HttpResponse<String> helloFromGithub(String webhookKey, String signature)
			throws IOException, InterruptedException {
		return signed(webhookKey, Map.of("X-Hub-Signature-256", "sha256=" + signature), SignedBody.HELLO);
	}

	public static String callPathOf(String webhookKey) {
		return WebhookRequests.PATH + "/" + webhookKey + "/call";
	}

	public HttpResponse<String> send(String method, String path, Map<String, String> headers, String body)
			throws IOException, InterruptedException {
		return send(method, path, headers, body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(body));
	}

	public HttpResponse<String> send(String method, String path, Map<String, String> headers,
			HttpRequest.BodyPublisher body) throws IOException, InterruptedException {
		return HTTP.send(requestOf(method, path, headers, body), HttpResponse.BodyHandlers.ofString());
	}

	/// For a request that the HTTP client of the JDK refuses or changes. The request must have the header
	/// `Connection: close`: the end of the connection is the end of the response.
	public String sendText(String request) throws IOException {
		try (Socket connection = new Socket(HttpCalls.SERVER_ADDRESS, port)) {
			connection.setSoTimeout((int) LONGEST_RAW_CALL.toMillis());
			connection.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
			return new String(connection.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private HttpRequest requestOf(String method, String path, Map<String, String> headers,
			HttpRequest.BodyPublisher body) {
		HttpRequest.Builder request = HttpRequest
			.newBuilder(URI.create("http://" + HttpCalls.SERVER_ADDRESS + ":" + port + path))
			.timeout(LONGEST_CALL)
			.method(method, body);
		headers.forEach(request::header);
		return request.build();
	}

	public static String runOf(HttpResponse<String> call) {
		assertThat(call.statusCode()).as("the status code of the call").isEqualTo(200);
		assertThat(mediaTypeOf(call).isCompatibleWith(MediaType.APPLICATION_JSON)).as("the call gives JSON").isTrue();
		return runIn(call.body());
	}

	public static String runOf(String response) {
		assertThat(statusCodeOf(response)).as("the status code of the call").isEqualTo(200);
		return runIn(response.substring(response.indexOf('{'), response.lastIndexOf('}') + 1));
	}

	public static int statusCodeOf(String response) {
		assertThat(response).as("the response").startsWith("HTTP/1.1 ");
		return Integer.parseInt(response.substring(9, 12));
	}

	private static String runIn(String body) {
		Map<String, Object> fields = WorkflowRequests.fieldsOf(body);
		assertThat(fields).as("the fields of the call").containsOnlyKeys("run");
		assertThat(fields.get("run")).as("the run ID").isInstanceOf(String.class);
		assertThat((String) fields.get("run")).as("the run ID").isNotBlank();
		return (String) fields.get("run");
	}

	public static void assertStartedARun(MockMvcTester mvc, HttpResponse<String> call) {
		assertThat(RunRequests.awaitTheEnd(mvc, runOf(call))).as("the run record").containsEntry("state", "completed");
	}

	public static void assertNotFound(HttpResponse<String> call) {
		assertProblem(call, 404, "webhook-not-found");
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

	/// Without the header `Date`, so that a test compares the answers to 2 calls.
	public static List<Object> answerOf(HttpResponse<String> call) {
		Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		headers.putAll(call.headers().map());
		headers.remove(HttpHeaders.DATE);
		return List.of(call.statusCode(), headers, call.body());
	}

	public static List<String> incorrectParametersOf(HttpResponse<String> call) {
		return errorsOf(call).stream().map(error -> error.get("field")).toList();
	}

	public static List<Map<String, String>> errorsOf(HttpResponse<String> call) {
		assertProblem(call, 400, "parameters-incorrect");
		assertThat(WorkflowRequests.fieldsOf(call.body())).as("the fields of the problem detail").containsKey("errors");
		return JsonPath.read(call.body(), "$.errors");
	}

	public static void assertShowsNoAccessKey(HttpResponse<String> call, Webhook webhook) {
		boolean shown = call.body().contains(webhook.accessKey())
				|| call.headers().map().toString().contains(webhook.accessKey());
		assertThat(shown).as("the access key in the response").isFalse();
	}

	public static void assertShowsNoAccessKey(String response, Webhook webhook) {
		assertThat(response.contains(webhook.accessKey())).as("the access key in the response").isFalse();
	}

	private static MediaType mediaTypeOf(HttpResponse<String> call) {
		return MediaType.parseMediaType(call.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse("none/none"));
	}

	public record Webhook(String key, String accessKey) {

		public String callPath() {
			return callPathOf(key);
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
