package io.opencelium.core.trigger.call;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.dispatch.PathLimitsForTriggers;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.BodiesAtALimit;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.path.PathLimits;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookParameterLimitsIntegrationTest {

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String THE_ID = """
			[ { "in": "body", "path": "$.id", "type": "number" } ]""";

	private static final String MAX_BODY_OF_A_CALL = "webhooks.max-body-size-mb";

	private static final String MAX_BODY_OF_A_PATH = "runs.max-response-size-mb";

	private static final int ONE_MEGABYTE = 1_048_576;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookParameterLimitsIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	ObjectProvider<PathLimitsForTriggers> pathLimits;

	private LoggedInUser owner;

	@BeforeEach
	void useTheDefaultSettings() {
		mongo.getCollection("settings").deleteMany(new Document());
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// The value of the parameter itself is correct. Without a parameter of the body, core does not read the body as JSON.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAtALimit")
	void callStartsNoRunOnlyWhenTheBodyIsAboveALimitAndTheWebhookHasAParameterOfTheBody(String name, String atTheLimit,
			String aboveTheLimit) throws Exception {
		Webhook webhook = aWebhook(THE_ID);
		Webhook withoutParameters = aWebhook("[]");
		Webhook withAParameterOfTheQuery = aWebhook("""
				[ { "in": "query", "path": "$.count", "type": "number" } ]""");

		assertIsRefusedWithoutARun(webhook, aboveTheLimit);

		WebhookCalls.runOf(call(webhook, atTheLimit));
		WebhookCalls.runOf(call(withoutParameters, aboveTheLimit));
		WebhookCalls.runOf(call(withAParameterOfTheQuery, aboveTheLimit));
	}

	static Stream<Arguments> bodiesAtALimit() {
		return BodiesAtALimit.ofEachFixedLimit();
	}

	@Test
	void callStartsARunWithTheSameBodyWhenAnInstallationAdminRaisesTheLimitOfABodyThatAPathReads() throws Exception {
		Webhook webhook = aWebhook(THE_ID);
		String aboveOneMegabyte = "{\"id\": 5, \"text\": \"" + "x".repeat(ONE_MEGABYTE) + "\"}";
		SettingsRequests.set(mvc, MAX_BODY_OF_A_CALL, "2");
		SettingsRequests.set(mvc, MAX_BODY_OF_A_PATH, "1");

		assertIsRefusedWithoutARun(webhook, aboveOneMegabyte);

		SettingsRequests.set(mvc, MAX_BODY_OF_A_PATH, "2");
		WebhookCalls.runOf(call(webhook, aboveOneMegabyte));
	}

	@Test
	void theLimitsOfTheCheckAreThe3SettingsOfTheExecutionDataWhenAnInstallationAdminChangesThem() {
		PathLimitsForTriggers limits = pathLimits.getIfAvailable();
		assertThat(limits).as("the limits of the execution data for the triggers").isNotNull();

		assertThat(limits.read()).as("the default limits").isEqualTo(new PathLimits(20, 5, 1000));

		SettingsRequests.set(mvc, MAX_BODY_OF_A_PATH, "3");
		SettingsRequests.set(mvc, "runs.max-path-seconds", "7");
		SettingsRequests.set(mvc, "runs.max-path-memory-mb", "256");
		assertThat(limits.read()).as("the changed limits").isEqualTo(new PathLimits(3, 7, 256));
	}

	@Test
	void makeKeepsTheWebhookOnlyWhenItHas100ParametersOrLess() {
		String workflow = aWorkflow();

		MvcTestResult tooMany = make(workflow, parameters(101));

		WebhookRequests.assertNamesOnly(tooMany, "parameters", "wrong-form");
		assertThat(mongo.getCollection("webhooks").countDocuments(new Document("workflowKey", workflow)))
			.as("the stored webhooks of the workflow").isZero();
		MvcTestResult read = WebhookRequests.read(mvc, owner.sessionJwt(),
				WebhookRequests.keyOf(make(workflow, parameters(100))));
		assertThat(WebhookRequests.fieldsOf(read).get("parameters")).as("the parameters of the read")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.hasSize(100);
	}

	private static String parameters(int number) {
		return IntStream.rangeClosed(1, number)
			.mapToObj(i -> "{ \"in\": \"query\", \"path\": \"$.field" + i + "\", \"type\": \"text\" }")
			.collect(Collectors.joining(", ", "[ ", " ]"));
	}

	private void assertIsRefusedWithoutARun(Webhook webhook, String body) throws Exception {
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = call(webhook, body);

		assertThat(WebhookCalls.errorsOf(call)).containsExactly(Map.of("field", "body", "problem", "wrong-form"));
		WebhookCalls.assertShowsNoAccessKey(call, webhook);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
	}

	private HttpResponse<String> call(Webhook webhook, String body) throws Exception {
		return new WebhookCalls(port).send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", "application/json"), body);
	}

	private MvcTestResult make(String workflow, String parameters) {
		return WebhookRequests.make(mvc, owner.sessionJwt(),
				WebhookRequests.makeBodyWithParameters(workflow, "Ticket system", LINK_AND_KEY, parameters));
	}

	private Webhook aWebhook(String parameters) {
		return WebhookCalls.makeWithParameters(mvc, owner.sessionJwt(), aWorkflow(), LINK_AND_KEY, parameters);
	}

	private String aWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString()));
	}

}
