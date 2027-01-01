package io.opencelium.execution.state;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// `getTickets_1` gets a title, `createCI_1` gets the ID of an object, and `sendReport_1` reads both. The external system holds
/// the request of `sendReport_1`, so the run is open there. Each value is random, so a hit in the files is a leak.
@Timeout(60)
class WorkingFileBytesTest {

	private static final String SECRET_VARIABLE = "apiKey";

	private static final String RETRY = "\"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 1 }";

	private static final String SPLIT = "\"split\": { \"list\": \"$.people\", \"maxItems\": 1 }";

	private static final String CONTINUE = "\"onError\": \"continue\"";

	private final String title = "Title-" + UUID.randomUUID();

	private final String object = "Object-" + UUID.randomUUID();

	private final String name = "Name-" + UUID.randomUUID();

	private final String apiKey = "Key-" + UUID.randomUUID();

	private final String password = "Password-" + UUID.randomUUID();

	private final String token = "Token-" + UUID.randomUUID();

	private final String keyInTheQuery = "Query-" + UUID.randomUUID();

	private final String pin = "Pin-" + UUID.randomUUID();

	private final String startValue = "Start-" + UUID.randomUUID();

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory);
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		engine.externalSystem()
			.stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
					{ "title": "%s", "people": [ { "pin": "%s", "name": "%s" } ] }""".formatted(title, pin, name))));
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/objects")).willReturn(okJson("{ \"id\": \"%s\" }".formatted(object))));
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	@Test
	void theFilesShowTheIdsAndTheAliasesButNoValueAndNoSecretWhenTheRunIsOpen() {
		engine.startUntilTheHeldRequest(theRun());

		engine.externalSystem()
			.verify(1, getRequestedFor(urlPathEqualTo("/tickets")).withHeader("X-Api-Key", equalTo(apiKey)));
		for (String readable : List.of(RUN, "acme", "getTickets_1", "createCI_1", "sendReport_1")) {
			assertTrue(DataDirectoryFiles.hold(dataDirectory, readable), readable + " in the files");
		}
		for (String hidden : List.of(title, object, name, apiKey, keyInTheQuery, pin, startValue, engine.url(), "$.title")) {
			assertFalse(DataDirectoryFiles.hold(dataDirectory, hidden), hidden + " in the files");
		}
	}

	@Test
	void theFilesGiveTheValuesForTheLaterNodeAndNoSecretWhenAPersonHasTheKeyOfTheRun() {
		engine.startUntilTheHeldRequest(theRun());

		List<String> values = WorkingFileCopy.of(dataDirectory, copies).savedValues(RUN, engine.runKey());

		assertTrue(values.stream().anyMatch(value -> value.contains(title)), "the title");
		assertTrue(values.stream().anyMatch(value -> value.contains(object)), "the ID of the object");
		assertFalse(values.stream().anyMatch(value -> value.contains(apiKey)), "the secret global variable");
	}

	/// The next process needs the calculated text after a crash, and no kept value of an earlier node has it. A request that
	/// continues needs it only for a later reader.
	@ParameterizedTest(name = "{0} node with {1}")
	@MethodSource("nodesWithCalculatedValues")
	void theFilesGiveTheCalculatedValuesOnlyWithTheKeyOfTheRunAndGiveNoSecretWhenTheirNodeIsOpen(String type,
			String fields) {
		String path = EngineWithAWorkingFile.HELD_PATH;
		engine.startUntilTheHeldRequest(
				aRunWithACalculatedText(type.equals("request") ? rawRequest(path, fields) : operation(path, fields),
						fields.equals(CONTINUE) ? "{#sendReport_1.rq.body.$.title} exists" : "1 == 1"));

		WorkingFileCopy copy = WorkingFileCopy.of(dataDirectory, copies);
		assertTrue(hasTheCalculatedText(copy), "the calculated text");
		for (String secret : List.of(apiKey, password, token)) {
			assertFalse(copy.savedValues(RUN, engine.runKey()).stream().anyMatch(value -> value.contains(secret)),
					secret + " in a saved value");
		}
		for (String hidden : List.of(title, "Report for ", name, pin, apiKey, password, token, engine.url())) {
			assertFalse(DataDirectoryFiles.hold(dataDirectory, hidden), hidden + " in the files");
		}
	}

	static Stream<Arguments> nodesWithCalculatedValues() {
		return Stream.of("request", "operation")
			.flatMap(type -> Stream.of(RETRY, SPLIT, CONTINUE).map(fields -> arguments(type, fields)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { RETRY, SPLIT })
	void theFilesHoldNoCalculatedValueWhenTheirNodeEndedAndNoByteOfItWhenCoreConfirmsTheEndOfTheRun(String fields) {
		AtomicReference<WorkingFileCopy> duringTheNode = new AtomicReference<>();
		engine.duringTheRequestTo("/reports", () -> duringTheNode.set(WorkingFileCopy.of(dataDirectory, copies)));
		engine.startUntilTheHeldRequest(aRunWithACalculatedText(rawRequest("/reports", fields), "1 == 1"));

		assertTrue(hasTheCalculatedText(duringTheNode.get()), "the calculated text during its node");
		assertFalse(hasTheCalculatedText(WorkingFileCopy.of(dataDirectory, copies)), "the calculated text after its node");

		assertEquals(RunEndState.COMPLETED, engine.letItEnd().state());
		engine.confirmEnd(RUN);
		assertHasNoByteOfTheRun(dataDirectory, duringTheNode.get().encryptedBytes());
	}

	@Test
	void confirmEndLeavesNoByteOfTheRunWhenTheRunEnded() {
		engine.startUntilTheHeldRequest(theRun());
		List<byte[]> encrypted = WorkingFileCopy.of(dataDirectory, copies).encryptedBytes();

		assertEquals(RunEndState.COMPLETED, engine.letItEnd().state());
		assertTrue(DataDirectoryFiles.hold(dataDirectory, RUN), "the run ID before the run record has the end state");
		assertTrue(DataDirectoryFiles.partsIn(dataDirectory, engine.jobMessage()) > 0,
				"the job message before the run record has the end state");
		engine.confirmEnd(RUN);

		assertHasNoByteOfTheRun(dataDirectory, encrypted);
	}

	@Test
	void answerLeavesNoByteOfTheRunWhenTheProcessCrashedDuringARequestAndCoreAnswersDelete() {
		engine.startUntilTheHeldRequest(theRun());
		Path ofTheNextProcess = WorkingFileCopy.of(dataDirectory, copies).directory();
		List<byte[]> encrypted = WorkingFileCopy.of(dataDirectory, copies).encryptedBytes();
		assertTrue(DataDirectoryFiles.hold(ofTheNextProcess, RUN), "the run ID after the crash");

		try (EngineWithAWorkingFile next = engine.nextProcess(ofTheNextProcess)) {
			next.answerEachSavedRun(new SavedRunAnswer.Delete());

			assertHasNoByteOfTheRun(ofTheNextProcess, encrypted);
		}
	}

	private boolean hasTheCalculatedText(WorkingFileCopy copy) {
		return copy.savedValues(RUN, engine.runKey()).stream().anyMatch(value -> value.contains("Report for " + title));
	}

	private void assertHasNoByteOfTheRun(Path directory, List<byte[]> encrypted) {
		for (String readable : List.of(RUN, "getTickets_1", "createCI_1", "sendReport_1")) {
			assertFalse(DataDirectoryFiles.hold(directory, readable), readable + " in the files");
		}
		assertEquals(0, DataDirectoryFiles.partsIn(directory, engine.jobMessage()), "the parts of the job message");
		assertFalse(encrypted.isEmpty(), "the encrypted values during the run");
		encrypted.forEach(
				bytes -> assertEquals(0, DataDirectoryFiles.partsIn(directory, bytes), "the parts of an encrypted value"));
	}

	private JobMessage theRun() {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("createCI_1"), new Step("sendReport_1"))
			.withNode("getTickets_1", """
					{ "type": "request", "method": "GET", "url": "%s/tickets",
					  "request": { "query": { "key": "%s", "start": "{#webhook.body.$.start}" },
					               "header": { "X-Api-Key": "{#global.%s}" } } }"""
				.formatted(engine.url(), keyInTheQuery, SECRET_VARIABLE))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "%s/objects",
					  "request": { "body": { "title": "Ticket {#getTickets_1.rs.body.$.title}",
					                         "names": "{#getTickets_1.rs.body.$.people[?(@.pin == '%s')].name}" } } }"""
				.formatted(engine.url(), pin))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "%s%s",
					  "request": { "body": { "title": "{#getTickets_1.rs.body.$.title}",
					                         "object": "{#createCI_1.rs.body.$.id}" } } }"""
				.formatted(engine.url(), EngineWithAWorkingFile.HELD_PATH))
			.withSecretVariable(SECRET_VARIABLE, engine.aSecretVariable(SECRET_VARIABLE, apiKey))
			.withStartData(new RunStartData(Map.of(), Map.of("Content-Type", List.of("application/json")),
					"{ \"start\": \"" + startValue + "\" }"))
			.jobMessage();
	}

	/// `sendReport_1` has the calculated text and a list of 1 person. The request of the last node is held too.
	private JobMessage aRunWithACalculatedText(String report, String condition) {
		engine.externalSystem()
			.stubFor(post(urlPathEqualTo("/login")).willReturn(okJson("{ \"token\": \"%s\" }".formatted(token))));
		NodeConnectorFixture connector = aConnector(engine.url());
		return WorkflowFixture
			.withOrder(new Step("getTickets_1"), new Step("sendReport_1"), new If("if_1", List.of(), List.of()),
					new Step("getCI_1"))
			.withNode("getTickets_1", NodeFixture.getOf(engine.url() + "/tickets"))
			.withNode("sendReport_1", report)
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }")
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH))
			.withSecretVariable(SECRET_VARIABLE, engine.aSecretVariable(SECRET_VARIABLE, apiKey))
			.withConnector("tickets", engine.withThePassword(connector, password))
			.withOperation("sendReport_1", connector.operation())
			.jobMessage();
	}

	private static String requestOf(String header) {
		return """
				"request": { "header": { %s },
				             "body": { "title": "Report for {#getTickets_1.rs.body.$.title}",
				                       "people": "{#getTickets_1.rs.body.$.people}" } }""".formatted(header);
	}

	private String rawRequest(String path, String fields) {
		return """
				{ "type": "request", "method": "POST", "url": "%s%s", %s, %s }"""
			.formatted(engine.url(), path, fields, requestOf("\"X-Api-Key\": \"{#global." + SECRET_VARIABLE + "}\""));
	}

	private static String operation(String path, String fields) {
		return NodeFixture.operationOf("POST", "{url}" + path, fields + ", "
				+ requestOf("\"Authorization\": \"{bearer}\", \"X-Password\": \"{password}\""));
	}

}
