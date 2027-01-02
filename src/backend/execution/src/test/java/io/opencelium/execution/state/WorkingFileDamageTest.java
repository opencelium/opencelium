package io.opencelium.execution.state;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadFactory;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRun;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The disk or a person can change the bytes of the working file while no process runs. A process must start also then.
@Timeout(60)
class WorkingFileDamageTest {

	private static final ThreadFactory THREADS = Thread.ofPlatform().daemon().factory();

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	private static final String TENANT = "acme-tenant";

	private static final String ALIAS = "getTickets_1";

	private static final String TITLE = "Title-" + UUID.randomUUID();

	private static final int PAGE_OF_SQLITE = 4096;

	private static final int HEADER_OF_SQLITE = 100;

	private final byte[] jobMessage = randomBytes();

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	@ParameterizedTest(name = "{0}")
	@MethodSource("damages")
	void openStartsWithAnEmptyFileAndKeepsTheNextRunWhenTheFileIsDamaged(UnaryOperator<byte[]> damage) {
		try (WorkingFile earlier = WorkingFile.open(dataDirectory, THREADS)) {
			saveAnOpenRun(earlier);
		}

		assertStartsWithAnEmptyFile(WorkingFileCopy.of(dataDirectory, copies).withTheBytes(damage).directory());
	}

	/// After a crash, the side file still has the last writes. SQLite would put them into the new file.
	@Test
	void openStartsWithAnEmptyFileAndKeepsTheNextRunWhenTheFileOfACrashIsDamaged() {
		WorkingFileCopy crash;
		try (WorkingFile crashed = WorkingFile.open(dataDirectory, THREADS)) {
			saveAnOpenRun(crashed);
			crash = WorkingFileCopy.of(dataDirectory, copies);
		}
		assertTrue(crash.writes() > 0, "the side file has writes");

		assertStartsWithAnEmptyFile(crash.withTheBytes(bytes -> new byte[bytes.length]).directory());
	}

	static Stream<Named<UnaryOperator<byte[]>>> damages() {
		return Stream.of(Named.of("the header has other bytes", bytes -> without(bytes, 0, HEADER_OF_SQLITE)),
				Named.of("the page with the run has no content", bytes -> withoutThePageOf(TENANT, bytes)),
				Named.of("the page with a step has no content", bytes -> withoutThePageOf(ALIAS, bytes)),
				Named.of("the run has another run ID than its index", WorkingFileDamageTest::withAnotherRunId),
				Named.of("the second half is missing", bytes -> Arrays.copyOf(bytes, bytes.length / 2)));
	}

	/// Each run sends `GET /tickets`, `GET /held` and then `POST /reports` with the title from the first answer. The crash comes
	/// during the second request.
	@ParameterizedTest(name = "{0}")
	@MethodSource("damagesOf1Run")
	void savedRunsLeavesOutAndDeletesOnlyTheDamagedRunAndTheOtherOneCompletesWhenTheFileHas2Runs(
			BiConsumer<WorkingFileCopy, EngineWithAWorkingFile> damage) {
		try (EngineWithAWorkingFile engine = new EngineWithAWorkingFile(dataDirectory)) {
			engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{ \"title\": \"" + TITLE + "\" }")));
			engine.start(aReportOfATitle(engine, OTHER_RUN));
			engine.start(aReportOfATitle(engine, RUN));
			engine.awaitTheRequests(4);
			WorkingFileCopy copy = WorkingFileCopy.of(dataDirectory, copies);
			damage.accept(copy, engine);
			Path files = copy.directory();

			try (EngineWithAWorkingFile next = engine.nextProcess(files)) {
				assertEquals(List.of(OTHER_RUN), next.savedRuns().stream().map(SavedRun::run).toList());
				assertFalse(DataDirectoryFiles.hold(files, RUN), "the run ID of the left-out run in the files");
				assertEquals(0, DataDirectoryFiles.partsIn(files, engine.jobMessage()),
						"the parts of the job message of the left-out run in the files");

				next.answer(OTHER_RUN, new Continue());

				RunEndReport end = next.awaitTheEnd();
				assertEquals(OTHER_RUN, end.run());
				assertEquals(RunEndState.COMPLETED, end.state());
				assertEquals(List.of("GET /held", "POST /reports"), next.requests(), "the requests of the other run");
			}
		}
	}

	static Stream<Named<BiConsumer<WorkingFileCopy, EngineWithAWorkingFile>>> damagesOf1Run() {
		return Stream.of(
				Named.of("a value is damaged", (copy, engine) -> copy.withADamagedValue(TITLE, RUN, engine.runKey())),
				Named.of("the tenant ID has a line break", (copy, _) -> copy
					.changedWith("UPDATE run SET tenant = 'a' || char(10) || 'me' WHERE id = '" + RUN + "'")),
				Named.of("the tenant ID is the one of another tenant",
						(copy, _) -> copy.changedWith("UPDATE run SET tenant = 'globex' WHERE id = '" + RUN + "'")));
	}

	private static JobMessage aReportOfATitle(EngineWithAWorkingFile engine, String run) {
		return WorkflowFixture.withOrder(new Step(ALIAS), new Step("getCI_1"), new Step("sendReport_1"))
			.withNode(ALIAS, NodeFixture.getOf(engine.url() + "/tickets"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "%s/reports",
					  "request": { "body": { "title": "{#getTickets_1.rs.body.$.title}" } } }""".formatted(engine.url()))
			.jobMessage(run, TenantId.of("acme"));
	}

	private void saveAnOpenRun(WorkingFile file) {
		Instant at = Instant.parse("2030-01-02T02:00:00Z");
		file.saveRun(RUN, TENANT, jobMessage);
		file.saveRunStart(RUN, at);
		file.saveStart(RUN, 1, ALIAS, List.of(), at);
	}

	private void assertStartsWithAnEmptyFile(Path files) {
		try (WorkingFile next = WorkingFile.open(files, THREADS)) {
			assertEquals(List.of(), next.savedRuns(), "the saved runs of the damaged file");
			assertFalse(DataDirectoryFiles.hold(files, RUN), "the run ID in the files");
			assertEquals(0, DataDirectoryFiles.partsIn(files, jobMessage), "the parts of the job message in the files");
			next.saveRun(OTHER_RUN, TENANT, jobMessage);
			next.saveStart(OTHER_RUN, 1, ALIAS, List.of(), Instant.parse("2030-01-02T02:05:00Z"));
		}

		try (WorkingFile last = WorkingFile.open(files, THREADS)) {
			assertEquals(List.of(OTHER_RUN), last.savedRuns().stream().map(StoredRun::id).toList());
			assertEquals(List.of(ALIAS), last.stateOf(OTHER_RUN).steps().stream().map(SavedStep::alias).toList());
		}
	}

	/// Changes only the row of the run, where the tenant ID comes directly after the run ID.
	private static byte[] withAnotherRunId(byte[] bytes) {
		int place = new String(bytes, StandardCharsets.ISO_8859_1).indexOf(RUN + TENANT);
		assertTrue(place > 0, "the file has the row of the run");
		byte[] damaged = bytes.clone();
		damaged[place] ^= 1;
		return damaged;
	}

	private static byte[] withoutThePageOf(String text, byte[] bytes) {
		int place = new String(bytes, StandardCharsets.ISO_8859_1).indexOf(text);
		assertTrue(place > PAGE_OF_SQLITE, text + " is after the first page");
		int page = place / PAGE_OF_SQLITE * PAGE_OF_SQLITE;
		return without(bytes, page, page + PAGE_OF_SQLITE);
	}

	private static byte[] without(byte[] bytes, int from, int to) {
		byte[] damaged = bytes.clone();
		Arrays.fill(damaged, from, to, (byte) 0);
		return damaged;
	}

	/// More than 1 page of SQLite.
	private static byte[] randomBytes() {
		byte[] bytes = new byte[10_000];
		new SecureRandom().nextBytes(bytes);
		return bytes;
	}

}
