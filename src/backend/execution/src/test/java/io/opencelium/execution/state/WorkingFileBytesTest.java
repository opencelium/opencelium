package io.opencelium.execution.state;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer;
import io.opencelium.execution.secrets.RunSecretCipher;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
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
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// `getTickets_1` gets a title, `createCI_1` gets the ID of an object, and `sendReport_1` reads both. The external system holds
/// the request of `sendReport_1`, so the run is open there. Each value is random, so a hit in the files is a leak.
@Timeout(60)
class WorkingFileBytesTest {

	private static final String SECRET_VARIABLE = "apiKey";

	private final String title = "Title-" + UUID.randomUUID();

	private final String object = "Object-" + UUID.randomUUID();

	private final String name = "Name-" + UUID.randomUUID();

	private final String apiKey = "Key-" + UUID.randomUUID();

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
			.withSecretVariable(SECRET_VARIABLE, new GlobalVariableData(null, encrypted(apiKey), Set.of(engine.url())))
			.withStartData(new RunStartData(Map.of(), Map.of("Content-Type", List.of("application/json")),
					"{ \"start\": \"" + startValue + "\" }"))
			.jobMessage();
	}

	private String encrypted(String secret) {
		return RunSecretCipher.encrypt(new SecretKeySpec(engine.runKey(), "AES"), RUN,
				CiphertextPlace.ofGlobalVariable(SECRET_VARIABLE), secret.getBytes(StandardCharsets.UTF_8));
	}

}
