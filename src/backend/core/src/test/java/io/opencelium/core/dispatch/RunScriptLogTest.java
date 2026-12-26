package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * No run record and no application log line holds the code, an input or the result of a script, the text that the code
 * prints, or the text of its error. This is also true when an operator sets the parent loggers to TRACE to search for a
 * fault, and the loggers of the libraries of the script engine too.
 * <p>
 * The external system answers with a title, which the script reads. The code has the name of a team. It prints the title
 * and the team with each function of {@code console}. In the first test, it returns the 2, and the next node sends them.
 * In the second test, it stops with an error whose name and text have them.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunScriptLogTest {

	/**
	 * The parents of the loggers of the application, of Spring, of Apache HttpClient, of Jayway JsonPath, of QuickJS4J and of
	 * Endive.
	 */
	private static final List<String> PARENT_LOGGERS = List.of("io.opencelium", "org.springframework", "org.apache",
			"com.jayway", "io.roastedroot", "run.endive");

	private static final String TICKETS = "/tickets";

	private static final String MESSAGES = "/messages";

	/** Prints the title and the team in some forms. The word TEAM is the place of its name. */
	private static final String PRINT = """
			const team = 'TEAM';
			console.log(title, team);
			console.info({ title, team });
			console.warn(title + team);
			console.error(new Error(title + team));
			console.debug([title, team]);
			console.log((title + team).repeat(1000));
			""";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunScriptLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final String title = "Title-" + UUID.randomUUID();

	private final String team = "Team-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("{ \"title\": \"" + title + "\" }")));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, null));
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheScriptWhenTheCodePrintsAndReturnsItsInput(CapturedOutput output) {
		Map<String, Object> run = runWithTheCode(PRINT + "return { title: title, team: team };");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(containing(title))
			.withRequestBody(containing(team)));
		assertNoValueIn(run, output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheScriptWhenTheCodeStopsWithAnErrorThatHasItsInput(CapturedOutput output) {
		Map<String, Object> run = runWithTheCode(
				PRINT + "const failure = new Error(title + team);\nfailure.name = title;\nthrow failure;");

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("script-failed");
		external.server().verify(0, postRequestedFor(urlPathEqualTo(MESSAGES)));
		assertNoValueIn(run, output);
	}

	/**
	 * Runs a workflow with a request, a script with the title as its input, and a request with the result. The loggers go to
	 * TRACE after the make of the workflow, so the log has only the lines of the run and of its read at this level.
	 *
	 * @param code the code, with the word TEAM in place of the team
	 * @return the run record after the end of the run
	 */
	private Map<String, Object> runWithTheCode(String code) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", """
				{ "type": "script", "inputs": { "title": "{#getTickets_1.rs.body.$.title}" }, "code": "CODE" }
				""".replace("CODE", code.replace("TEAM", team).replace("\n", "\\n")));
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/messages",
				  "request": { "body": { "result": "{#script_1.result}" } } }
				""");
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withNodes(nodes)
					.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.TRACE));
		String run = RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key));
		return RunRequests.awaitTheEnd(mvc, run);
	}

	/** The first check shows that the loggers write their lines at the level TRACE. */
	private void assertNoValueIn(Map<String, Object> run, CapturedOutput output) {
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		assertThat(run.toString()).as("the run record").doesNotContain(title, team);
		assertThat(output.getAll()).as("the application log").doesNotContain(title, team);
	}

	@SuppressWarnings("unchecked")
	private static List<Object> codesOf(Map<String, Object> run) {
		return ((List<Map<String, Object>>) run.get("errors")).stream().map(error -> error.get("code")).toList();
	}

}
