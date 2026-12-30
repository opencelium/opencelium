package io.opencelium.core.trigger.call;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookCallMethodsTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookCallMethodsTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private Webhook webhook;

	/// The call form `link-only` accepts the access key in the link and in the header.
	@BeforeEach
	void makeAWebhookWithLinkOnly() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String body = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString();
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt, body));
		webhook = WebhookCalls.make(mvc, sessionJwt, workflow, "link-only");
	}

	@ParameterizedTest(name = "{0} with the access key in the header")
	@ValueSource(strings = { "GET", "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS" })
	void callGives405AndStartsNoRunWhenThePathWithoutTheAccessKeyDoesNotHaveTheMethod(String method) throws Exception {
		assertGives405AndStartsNoRun(method, webhook, webhook.callPath(), "POST");
	}

	@ParameterizedTest(name = "{0} with the access key in the link")
	@ValueSource(strings = { "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS" })
	void callGives405AndStartsNoRunWhenThePathWithTheAccessKeyDoesNotHaveTheMethod(String method) throws Exception {
		assertGives405AndStartsNoRun(method, webhook, webhook.link(), "GET", "POST");
	}

	/// A look at the webhook would give 404 here, and the 2 answers would show which webhook keys exist.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS" })
	void callGives405WhenNoWebhookHasTheKey(String method) throws Exception {
		Webhook unknown = new Webhook("no-webhook", webhook.accessKey());

		assertGives405AndStartsNoRun(method, unknown, unknown.callPath(), "POST");
		assertGives405AndStartsNoRun(method, unknown, unknown.link(), "GET", "POST");
	}

	/// Tomcat answers this method itself, so its response does not have the form of core.
	@Test
	void callGives405WithoutTheAccessKeyAndStartsNoRunWhenTheMethodIsTrace() throws Exception {
		sendAndExpect405WithoutARun("TRACE", webhook, webhook.link());
	}

	private void assertGives405AndStartsNoRun(String method, Webhook called, String path, String... allowed)
			throws Exception {
		HttpResponse<String> call = sendAndExpect405WithoutARun(method, called, path);

		assertThat(call.headers().allValues(HttpHeaders.ALLOW).stream().flatMap(value -> Stream.of(value.split(","))))
			.as("the methods in the header Allow")
			.map(String::strip)
			.containsExactlyInAnyOrder(allowed);
		// A response to HEAD has no body.
		if (!method.equals("HEAD")) {
			assertThat(WebhookCalls.codeOfTheProblem(call, 405)).as("the error code")
				.isInstanceOfSatisfying(String.class, code -> assertThat(code).isNotBlank());
		}
	}

	private HttpResponse<String> sendAndExpect405WithoutARun(String method, Webhook called, String path)
			throws Exception {
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = new WebhookCalls(port).send(method, path,
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, called.accessKey()), "");

		assertThat(call.statusCode()).as("the status code").isEqualTo(405);
		WebhookCalls.assertShowsNoAccessKey(call, called);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
		return call;
	}

}
