package io.opencelium.core.workflow.template;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.havingExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of the make of a webhook has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class LegacyTemplateRunIntegrationTest {

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateRunIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711 }")));
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void forgetTheEarlierRequests() {
		external.server().resetRequests();
	}

	/// The old file starts with a webhook step, which has no equal part in a workflow.
	@Test
	void runFailsWithoutARequestAndNamesEachWarningOfTheUploadWhenTheWorkflowComesFromAnOldFile() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode file = OldTemplateFiles.withSteps(OldTemplateFiles.webhook("0", "start.billing"),
				OldTemplateFiles.method("1", "tickets.read"));

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(), file.toString());
		String template = WorkflowTemplateRequests.keyOf(upload);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), template);
		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), useOf(owner, template));

		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(upload), "$.warnings");
		assertThat(warnings).as("the warnings of the upload").isNotEmpty()
			.allSatisfy(warning -> assertThat(warning).containsEntry("code", "stop-script")
				.containsOnlyKeys("alias", "path", "code", "cause", "message", "repair"));
		assertThat(warnings).extracting(warning -> warning.get("alias")).contains("script_1");
		assertThat(read).as("the read of the workflow template").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read").containsEntry("warnings", warnings);
		assertThat(errorsOfAFailed(run)).as("the errors of the run").containsExactlyInAnyOrderElementsOf(warnings);
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	/// The stop script in the IF is in place of a number with more digits than the database keeps.
	@Test
	void runSendsTheRequestsOnlyAfterTheRepairWhenAnOldFileHas2OpenPlacesAnd1IsInAnIf() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode ticket = OldTemplateFiles.method("1", "tickets.read").put("color", "#FFCFB5");
		ObjectNode object = withPost(OldTemplateFiles.withFields(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("2_0", "objects.make"), "{url}/objects"),
				"{ \"title\": \"New\", \"id\": 12345678901234567890123456789012345 }"));
		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(),
				OldTemplateFiles.withSteps(OldTemplateFiles.webhook("0", "start.billing"), ticket,
						OldTemplateFiles.condition("2", "{%#FFCFB5.(response).body.$.id%} = 4711"), object)
					.toString());
		String workflow = useOf(owner, WorkflowTemplateRequests.keyOf(upload));

		Map<String, Object> before = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(errorsOfAFailed(before)).as("the errors before the repair")
			.allSatisfy(error -> assertThat(error).containsEntry("code", "stop-script"))
			.extracting(error -> error.get("path"))
			.containsExactlyInAnyOrder("/draft/nodes/script_1", "/draft/nodes/objects_make_1/request/body/id");
		external.server().verify(0, anyRequestedFor(anyUrl()));

		assertThat(WorkflowRequests.patch(mvc, owner.sessionJwt(), workflow, "\"1\"", """
				[ { "op": "remove", "path": "/draft/nodes/script_1" }, { "op": "remove", "path": "/draft/order/0" },
				  { "op": "replace", "path": "/draft/nodes/objects_make_1/request/body/id", "value": 4711 } ]
				""")).as("the repair").hasStatusOk();
		Map<String, Object> after = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(after).as("the run after the repair")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of());
		external.server().verify(2, anyRequestedFor(anyUrl()));
		external.server().verify(1, getRequestedFor(urlPathEqualTo("/tickets")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/objects"))
			.withRequestBody(equalToJson("{ \"title\": \"New\", \"id\": 4711 }")));
	}

	/// The values have each text that gets an escape, so the external system must get the texts of the old file.
	@Test
	void runSendsTheHeaderTheQueryAndTheBodyOfTheOldRequestWhenTheWorkflowComesFromAnOldFile() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode method = withPost(OldTemplateFiles.withFields(OldTemplateFiles.withHeader(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("0", "tickets.make"),
						"{url}/tickets/id:4711?tag=a&tag=b&note=see%20%7B%23draft%7D"),
				"{ \"X-Api-Key\": \"{apiKey}\", \"X-Note\": \"see {#draft}\" }"),
				"{ \"title\": \"see {#draft}\", \"count\": 5 }"));

		Map<String, Object> run = runOf(owner, OldTemplateFiles.withSteps(method));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		external.server().verify(1, anyRequestedFor(anyUrl()));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/tickets/id:4711"))
			.withQueryParam("tag", havingExactly("a", "b"))
			.withQueryParam("note", equalTo("see {#draft}"))
			.withHeader("X-Api-Key", matching("Key-.+"))
			.withHeader("X-Note", equalTo("see {#draft}"))
			.withRequestBody(equalToJson("{ \"title\": \"see {#draft}\", \"count\": 5 }")));
	}

	@Test
	void runFailsBeforeItsFirstRequestWhenTheOldHeaderAuthorizationOfALaterNodeWasTyped() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode withATypedCredential = OldTemplateFiles.withHeader(
				withPost(OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1", "objects.make"), "{url}/objects")),
				"{ \"Authorization\": \"Basic abc\" }");

		Map<String, Object> run = runOf(owner,
				OldTemplateFiles.withSteps(withPost(OldTemplateFiles.method("0", "tickets.make")), withATypedCredential));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error of the run").containsEntry("alias", "script_1")
			.containsEntry("path", "/draft/nodes/script_1")
			.containsEntry("code", "stop-script");
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	/// The database keeps 34 digits of a number, so a save refuses the field.
	@Test
	void runFailsWithoutARequestWhenAFieldOfAnOldBodyHasAStopScript() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode method = withPost(OldTemplateFiles.withFields(OldTemplateFiles.method("0", "tickets.make"),
				"{ \"title\": \"New\", \"id\": 12345678901234567890123456789012345 }"));

		Map<String, Object> run = runOf(owner, OldTemplateFiles.withSteps(method));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error of the run").containsEntry("alias", "tickets_make_1")
			.containsEntry("path", "/draft/nodes/tickets_make_1/request/body/id")
			.containsEntry("code", "stop-script");
		external.server().verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void runSendsTheRequestForEachElementOfTheListWhenAnOldLoopGoesThroughIt() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode close = withPost(OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1_0", "tickets.close"),
				"{url}/queue/{%#FFCFB5.(response).body.$.result[i].id%}/close"));

		Map<String, Object> run = runOf(owner, OldTemplateFiles.withSteps(theListOf2Tickets(),
				OldTemplateFiles.loopOver("1", "i", "#FFCFB5.(response).body.$.result[]"), close));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		external.server().verify(3, anyRequestedFor(anyUrl()));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/queue/11/close")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/queue/12/close")));
	}

	@Test
	void runReadsTheRoundWithTheSameNumberWhenTheMethodOfAnOldReferenceIsInAnotherLoop() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		external.server().stubFor(post(urlPathEqualTo("/queue/11/close")).willReturn(okJson("{ \"id\": 811 }")));
		external.server().stubFor(post(urlPathEqualTo("/queue/12/close")).willReturn(okJson("{ \"id\": 812 }")));
		ObjectNode close = withPost(OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1_0", "tickets.close"),
				"{url}/queue/{%#FFCFB5.(response).body.$.result[i].id%}/close"))
			.put("color", "#9EC798");
		ObjectNode note = withPost(OldTemplateFiles.withFields(OldTemplateFiles.withEndpoint(
				OldTemplateFiles.method("2_0", "notes.make"), "{url}/notes"),
				"{ \"ticket\": \"#FFCFB5.(response).body.$.result[i].id\", \"closed\": \"#9EC798.(response).body.$.id\" }"));

		Map<String, Object> run = runOf(owner,
				OldTemplateFiles.withSteps(theListOf2Tickets(),
						OldTemplateFiles.loopOver("1", "i", "#FFCFB5.(response).body.$.result[]"), close,
						OldTemplateFiles.loopOver("2", "i", "#FFCFB5.(response).body.$.result[]"), note));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		external.server().verify(2, postRequestedFor(urlPathEqualTo("/notes")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/notes"))
			.withRequestBody(equalToJson("{ \"ticket\": 11, \"closed\": 811 }")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/notes"))
			.withRequestBody(equalToJson("{ \"ticket\": 12, \"closed\": 812 }")));
	}

	@Test
	void runReadsTheValuesOfTheCallInTheirTypesWhenAnOldFileHasWebhookValues() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode method = withPost(OldTemplateFiles.withFields(OldTemplateFiles.method("0", "tickets.make"), """
				{ "id": "${ticketId:string}", "count": "${count:integer}", "open": "${open:boolean}",
				  "team": "${ticket.team}" }"""));
		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(),
				OldTemplateFiles.withSteps(method).toString());
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(),
				useOf(owner, WorkflowTemplateRequests.keyOf(upload)), "link-and-key");

		HttpResponse<String> call = new WebhookCalls(port).send("POST", webhook.callPath() + "?count=5&open=true",
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", "application/json"),
				"{ \"ticketId\": 4711, \"ticket\": { \"team\": \"eu\" } }");

		assertThat(RunRequests.awaitTheEnd(mvc, WebhookCalls.runOf(call))).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of());
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/tickets")).withRequestBody(
				equalToJson("{ \"id\": \"4711\", \"count\": 5, \"open\": true, \"team\": \"eu\" }")));
	}

	@Test
	void runExecutes1RoundForEachFieldAndForEachPartWhenAnOldFileHasTheOtherLoops() throws Exception {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode field = withPost(OldTemplateFiles.withFields(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("0_0", "fields.make"), "{url}/fields"),
				"{ \"name\": \"${fields[i]~:string}\", \"value\": \"${fields['i']}\" }"));
		ObjectNode tag = withPost(OldTemplateFiles.withFields(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1_0", "tags.make"), "{url}/tags"),
				"{ \"tag\": \"${tags[i]~:string}\" }"));
		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(),
				OldTemplateFiles
					.withSteps(OldTemplateFiles.loopOverFields("0", "i", "${fields:object}"), field,
							OldTemplateFiles.loopOverParts("1", "i", "${tags:string}", ";"), tag)
					.toString());
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(),
				useOf(owner, WorkflowTemplateRequests.keyOf(upload)), "link-and-key");

		HttpResponse<String> call = new WebhookCalls(port).send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", "application/json"),
				"{ \"fields\": { \"color\": \"red\", \"size\": 5 }, \"tags\": \"a;;b;;\" }");

		assertThat(WorkflowRequests.fieldsOf(upload)).as("the upload").containsEntry("warnings", List.of());
		Map<String, Object> run = RunRequests.awaitTheEnd(mvc, WebhookCalls.runOf(call));
		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("loop_1")).as("the LOOP with forin")
			.containsEntry("rounds", Map.of("total", 2, "ended", 2));
		assertThat(nodesOf(run).get("loop_2")).as("the LOOP with SplitString")
			.containsEntry("rounds", Map.of("total", 3, "ended", 3));
		assertThat(bodiesOf("/fields")).as("the requests in the LOOP with forin")
			.containsExactlyInAnyOrder(WorkflowRequests.fieldsOf("{ \"name\": \"color\", \"value\": \"red\" }"),
					WorkflowRequests.fieldsOf("{ \"name\": \"size\", \"value\": 5 }"));
		assertThat(bodiesOf("/tags")).as("the requests in the LOOP with SplitString")
			.containsExactlyInAnyOrder(Map.of("tag", "a"), Map.of("tag", ""), Map.of("tag", "b"));
	}

	@Test
	void runSendsTheValueOfTheEarlierResponseWhenAnOldFieldBindingOnlyCopiesIt() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode note = withPost(OldTemplateFiles.withFields(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1", "notes.make"), "{url}/notes"),
				"{ \"ticket\": \"Old value\", \"kind\": \"sync\" }"))
			.put("color", "#9EC798");

		Map<String, Object> run = runOf(owner,
				OldTemplateFiles.withFieldBindings(OldTemplateFiles.withSteps(theListOf2Tickets(), note),
						OldTemplateFiles.fieldBinding("#9EC798", "body.$.ticket")));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/notes"))
			.withRequestBody(equalToJson("{ \"ticket\": 11, \"kind\": \"sync\" }")));
	}

	@Test
	void runSendsTheResultOfTheOldCodeInEachRoundWhenAnOldFieldBindingHasAScript() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		List<String> references = List.of("#FFCFB5.(response).body.$.result[i].id");
		ObjectNode note = withPost(OldTemplateFiles.withFields(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1_0", "notes.make"), "{url}/notes"),
				"{ \"title\": \"Old value\", \"team\": \"Old value\", \"kind\": \"sync\" }"))
			.put("color", "#9EC798");
		ObjectNode file = OldTemplateFiles.withSteps(theListOf2Tickets(),
				OldTemplateFiles.loopOver("1", "i", "#FFCFB5.(response).body.$.result[]"), note);

		Map<String, Object> run = runOf(owner, OldTemplateFiles.withFieldBindings(file,
				OldTemplateFiles.fieldBindingFrom(references, "#9EC798", "body.$.title",
						"var number = VAR_0 + 1;\nRESULT_VAR = 'T-' + number;"),
				OldTemplateFiles.fieldBindingFrom(references, "#9EC798", "body.$.team", "var number = VAR_0;")));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		external.server().verify(2, postRequestedFor(urlPathEqualTo("/notes")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/notes"))
			.withRequestBody(equalToJson("{ \"title\": \"T-12\", \"team\": null, \"kind\": \"sync\" }")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/notes"))
			.withRequestBody(equalToJson("{ \"title\": \"T-13\", \"team\": null, \"kind\": \"sync\" }")));
	}

	@Test
	void runExecutesTheStepsInTheIfOnlyWhenTheConvertedConditionIsTrue() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode ticket = OldTemplateFiles
			.withEndpoint(OldTemplateFiles.method("0", "tickets.read"), "{url}/queue/11")
			.put("color", "#FFCFB5");
		ObjectNode decision = OldTemplateFiles.condition("1", "{%#FFCFB5.(response).body.$.state%} AllowList 'op%,new'"
				+ " && {%#FFCFB5.(response).body.$.tags[*]%} NotContains 'done'");
		ObjectNode close = withPost(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("1_0", "tickets.close"), "{url}/queue/11/close"));
		ObjectNode note = withPost(
				OldTemplateFiles.withEndpoint(OldTemplateFiles.method("2", "notes.make"), "{url}/notes"));
		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(),
				OldTemplateFiles.withSteps(ticket, decision, close, note).toString());
		String workflow = useOf(owner, WorkflowTemplateRequests.keyOf(upload));

		Map<String, Object> withTrue = runWith(owner, workflow,
				"{ \"state\": \"OPEN\", \"tags\": [ \"vip\" ] }");
		Map<String, Object> withFalse = runWith(owner, workflow,
				"{ \"state\": \"OPEN\", \"tags\": [ \"vip\", \"done\" ] }");

		assertThat(WorkflowRequests.fieldsOf(upload)).as("the upload").containsEntry("warnings", List.of());
		assertThat(List.of(withTrue, withFalse)).as("the run records")
			.allSatisfy(run -> assertThat(run).containsEntry("state", "completed").containsEntry("errors", List.of()));
		assertThat(nodesOf(withTrue).get("tickets_close_1")).as("the step in the IF for true")
			.containsEntry("state", "done");
		assertThat(nodesOf(withFalse).get("tickets_close_1")).as("the step in the IF for false")
			.isEqualTo(Map.of("state", "not-started"));
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/queue/11/close")));
		external.server().verify(2, postRequestedFor(urlPathEqualTo("/notes")));
	}

	private Map<String, Object> runWith(LoggedInUser owner, String workflow, String ticket) {
		external.server().stubFor(get(urlPathEqualTo("/queue/11")).willReturn(okJson(ticket)));
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);
	}

	private static List<Map<String, Object>> bodiesOf(String path) {
		return external.server()
			.findAll(postRequestedFor(urlPathEqualTo(path)))
			.stream()
			.map(request -> WorkflowRequests.fieldsOf(request.getBodyAsString()))
			.toList();
	}

	private static ObjectNode theListOf2Tickets() {
		external.server().stubFor(get(urlPathEqualTo("/queue"))
			.willReturn(okJson("{ \"result\": [ { \"id\": 11 }, { \"id\": 12 } ] }")));
		return OldTemplateFiles.withEndpoint(OldTemplateFiles.method("0", "tickets.read"), "{url}/queue")
			.put("color", "#FFCFB5");
	}

	private static ObjectNode withPost(ObjectNode method) {
		((ObjectNode) method.get("request")).put("method", "POST");
		return method;
	}

	private Map<String, Object> runOf(LoggedInUser owner, ObjectNode file) {
		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(), file.toString());
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(),
				useOf(owner, WorkflowTemplateRequests.keyOf(upload)));
	}

	private String useOf(LoggedInUser owner, String template) {
		String connector = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner,
				ConnectorRequests.uploadTheConnectorDesk(mvc, owner), "Desk Berlin", Map.of("url", external.url()));
		return WorkflowRequests.keyOf(WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template,
				WorkflowTemplateRequests.useBody("Sync " + UUID.randomUUID(), Map.of("connector_1", connector))
					.toString()));
	}

}
