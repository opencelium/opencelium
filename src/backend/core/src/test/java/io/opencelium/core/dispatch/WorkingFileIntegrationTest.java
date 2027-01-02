package io.opencelium.core.dispatch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/// The first node sends the API key of a connector and gets a title. The external system holds the answer to the second node, so
/// the run stays open.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkingFileIntegrationTest {

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(15);

	private static final String OBJECTS = "/objects";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkingFileIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	private final String apiKey = "Key-" + UUID.randomUUID();

	private final String title = "Title-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void holdTheSecondNodeOfTheRun() {
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo("/status"))
			.willReturn(okJson("{ \"title\": \"%s\" }".formatted(title))));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("{}")));
		external.holdAnswersTo(OBJECTS);
	}

	@AfterEach
	void letTheRunEnd() {
		external.release();
	}

	@Test
	void theFilesShowNoValueAndNoSecretAndOtherUsersHaveNoAccessWhenTheRunIsOpen() {
		String run = startUntilTheSecondRequest();

		assertThat(DataDirectoryFiles.hold(dataDir, run)).as("the run ID in the files").isTrue();
		assertThat(DataDirectoryFiles.hold(dataDir, apiKey)).as("the API key in the files").isFalse();
		assertThat(DataDirectoryFiles.hold(dataDir, title)).as("the title in the files").isFalse();
		assertThat(DataDirectoryFiles.below(dataDir)).filteredOn(Files::isRegularFile)
			.allSatisfy(file -> assertThat(Files.getPosixFilePermissions(file)).as("the access to " + file)
				.isSubsetOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
						PosixFilePermission.OWNER_EXECUTE));
	}

	/// Core confirms the end after it wrote the end state, so the run record can show the end some milliseconds earlier.
	@Test
	void theFilesHoldNoDataOfTheRunWhenTheRunRecordHasTheEndState() {
		String run = startUntilTheSecondRequest();
		assertThat(DataDirectoryFiles.hold(dataDir, run)).as("the run ID during the run").isTrue();

		external.release();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
		await("the delete of the data").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(List.of(run, "getStatus_1", "createCI_1"))
				.noneMatch(text -> DataDirectoryFiles.hold(dataDir, text)));
	}

	@Test
	void aSecondCoreStopsAtItsStartWithTheDirectoryInTheErrorWhenItHasTheSameDataDirectory(CapturedOutput output) {
		assertThatThrownBy(() -> CoreStartup
			.run(Map.of(), dataDir, CoreStartup.mongoUri(LocalMongo.uriFor(WorkingFileIntegrationTest.class)))
			.close())
			.satisfies(failure -> assertThat(withItsCauses(failure)).filteredOn(BootstrapPropertyException.class::isInstance)
				.singleElement()
				.isInstanceOfSatisfying(BootstrapPropertyException.class, refused -> {
					assertThat(refused.propertyName()).isEqualTo(OpenCeliumProperties.DATA_DIR);
					assertThat(refused).hasMessageContaining(dataDir.toString());
				}));

		// Only in this order: a normal start also logs the directory, as the place of the master key.
		assertThat(output.getAll()).containsSubsequence("APPLICATION FAILED TO START", dataDir.toString(),
				"Property: " + OpenCeliumProperties.DATA_DIR);
	}

	/// Spring puts the exception of a bean into exceptions of its own.
	private static Stream<Throwable> withItsCauses(Throwable failure) {
		return Stream.iterate(failure, Objects::nonNull, Throwable::getCause);
	}

	private String startUntilTheSecondRequest() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				WorkflowFixture.withNodes(nodesWith(makeAConnector(sessionJwt)))
					.put("name", "Sync " + UUID.randomUUID())
					.toString()));
		String run = RunRequests.runOf(RunRequests.start(mvc, sessionJwt, workflow));
		await("the second request").atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server()
				.verify(1, postRequestedFor(urlPathEqualTo(OBJECTS)).withRequestBody(containing(title))));
		external.server().verify(1, getRequestedFor(urlPathEqualTo("/status")).withHeader("X-Api-Key", equalTo(apiKey)));
		return run;
	}

	private String makeAConnector(String sessionJwt) {
		String invoker = InvokerRequests.keysOf(InvokerRequests.upload(mvc, sessionJwt,
				InvokerRequests.xmlFile("status-desk.xml", InvokerFiles.statusDesk("{url}/status", true, ""))))
			.getFirst();
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, sessionJwt,
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invoker,
						Map.of("url", external.url(), "apiKey", apiKey))
					.toString()));
	}

	private static Map<String, String> nodesWith(String connector) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getStatus_1", """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status",
				  "request": { "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(connector));
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "%s%s",
				  "request": { "body": { "title": "{#getStatus_1.rs.body.$.title}" } } }
				""".formatted(external.url(), OBJECTS));
		return nodes;
	}

}
