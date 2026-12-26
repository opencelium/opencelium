package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A script reads and writes dates in the time zone of the applied settings of its workflow: the choice of the workflow, or
 * the time zone of the tenant, or the one of the host. {@code toISOString} gives the time in UTC.
 * <p>
 * The external system answers with a ticket that has 2 times in UTC, 07:00 in January and 07:00 in July. The script reads
 * the local hour of each one, and it changes the local time 08:00 in January into UTC. The next request sends the 3 values
 * to the external system. The host has the time zone {@code Asia/Kathmandu}, whose local time is 5 hours and 45 minutes later
 * than UTC. The default admin of the setup makes and starts each workflow.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunScriptDateIntegrationTest {

	private static final String TIME_ZONE = "workflows.time-zone";

	private static final TimeZone BEFORE = TimeZone.getDefault();

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunScriptDateIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	/** The application starts after this method, so it reads this time zone from the host. */
	@BeforeAll
	static void setTheTimeZoneOfTheHostAndStartTheExternalSystem() {
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"));
		external = new FakeExternalSystem();
	}

	/** The time zone belongs to the JVM, so it must not stay for the next test class. */
	@AfterAll
	static void setTheTimeZoneAsBeforeAndStopTheExternalSystem() {
		TimeZone.setDefault(BEFORE);
		external.close();
	}

	@BeforeEach
	void resetTheSettingsAndTheExternalSystem() {
		for (String collection : List.of("settings", "tenant_settings")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "openedAt": "2030-01-15T07:00:00Z", "closedAt": "2030-07-15T07:00:00Z" }""")));
	}

	/** The tenant has another time zone, and the choice of the workflow comes before it. */
	@Test
	void runSendsTheLocalHoursOfBerlinWhenTheWorkflowHasThisTimeZone() {
		SettingsRequests.set(mvc, TIME_ZONE, "\"Australia/Sydney\"");
		ObjectNode workflow = aScriptWithDatesBetween2Requests();
		workflow.putObject("settings").put("timeZone", "Europe/Berlin");

		runToItsEnd(make(workflow));

		assertTheMessage("{ \"dates\": [ 8, 9, \"2030-01-15T07:00:00.000Z\" ] }");
	}

	@Test
	void runUsesTheTimeZoneOfTheHostUntilTheTenantHasOneWhenTheWorkflowHasNoTimeZone() {
		String key = make(aScriptWithDatesBetween2Requests());

		runToItsEnd(key);
		assertTheMessage("{ \"dates\": [ 12, 12, \"2030-01-15T02:15:00.000Z\" ] }");

		SettingsRequests.set(mvc, TIME_ZONE, "\"Australia/Sydney\"");
		runToItsEnd(key);
		assertTheMessage("{ \"dates\": [ 18, 17, \"2030-01-14T21:00:00.000Z\" ] }");
	}

	/** Asserts that the external system got a message with this JSON body 1 time. */
	private static void assertTheMessage(String body) {
		external.server().verify(1,
				postRequestedFor(urlPathEqualTo("/messages")).withRequestBody(equalToJson(body)));
	}

	/**
	 * @return a workflow with the raw request {@code getTickets_1}, then the script node {@code script_1}, and then the raw
	 *         request {@code notify_1} with the result of the script in its body
	 */
	private static ObjectNode aScriptWithDatesBetween2Requests() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", """
				{ "type": "script",
				  "inputs": { "openedAt": "{#getTickets_1.rs.body.$.openedAt}",
				              "closedAt": "{#getTickets_1.rs.body.$.closedAt}" },
				  "code": "return [new Date(openedAt).getHours(), new Date(closedAt).getHours(), \
				new Date('2030-01-15T08:00').toISOString()];" }
				""");
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/messages",
				  "request": { "body": { "dates": "{#script_1.result}" } } }
				""");
		return WorkflowFixture.withNodes(nodes);
	}

	/**
	 * Makes the workflow for the default admin with a workflow name of its own, and gives its key. Each URL with the host
	 * {@code api.example.com} gets the address of the external system.
	 */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	/** Starts the workflow and asserts that its run is completed. */
	private void runToItsEnd(String key) {
		MvcTestResult start = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
		RunAssertions.assertWaiting(start);
		assertThat(RunRequests.awaitTheEnd(mvc, RunRequests.runOf(start))).as("the run record")
			.containsEntry("state", "completed");
	}

}
