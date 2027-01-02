package io.opencelium.execution.state;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.testsupport.fake.DiskWithoutWrites;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serviceUnavailable;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Without a write, a later process does not know what the run sent. So a run on a full disk fails and sends nothing more. The
/// run sends `GET /tickets`, `GET /held` and `POST /reports`, in this order.
@Timeout(60)
class WorkingFileFullDiskTest {

	private static final String OTHER_RUN = "5a0b1d38e2c95f70b46d81e32fa9c704";

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	private volatile DiskWithoutWrites disk;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory);
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 7 }")));
	}

	@AfterEach
	void freeTheDiskAndStopTheEngine() {
		if (disk != null) {
			disk.close();
		}
		if (engine != null) {
			engine.close();
		}
	}

	@Test
	void theRunFailsWithSavedDataNotUsableAndSendsNothingMoreWhenTheDiskIsFullDuringARequest() {
		engine.startUntilTheHeldRequest(aSequence(RUN));
		disk = DiskWithoutWrites.refuseEachWrite();

		RunEndReport end = engine.letItEnd();

		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null saved-data-not-usable");
		assertEquals(List.of("GET /tickets", "GET /held"), engine.requests());
	}

	/// The file has the start of the node, but not the mark of its open request. A later process would send the `POST` again.
	@Test
	void theRunFailsWithSavedDataNotUsableAndThePostDoesNotGoOutWhenTheDiskIsFullDirectlyBeforeIt() {
		engine.reports().atTheStartOfTheNode("sendReport_1", () -> disk = DiskWithoutWrites.refuseEachWrite());
		engine.startUntilTheHeldRequest(aSequence(RUN));

		RunEndReport end = engine.letItEnd();

		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "null null saved-data-not-usable");
		assertEquals(List.of("GET /tickets", "GET /held"), engine.requests());
	}

	/// The other run waits 300 seconds for its next try, so it writes nothing itself during this time.
	@Test
	void eachOpenRunFailsWithSavedDataNotUsableWhenTheWriteOf1RunFails() {
		engine.externalSystem().stubFor(any(urlPathEqualTo("/objects")).willReturn(serviceUnavailable()));
		engine.start(WorkflowFixture.withOrder(new Step("createCI_1"))
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "%s/objects",
					  "retry": { "maxAttempts": 3, "delaySeconds": 300 } }""".formatted(engine.url()))
			.jobMessage(OTHER_RUN, TenantId.of("globex")));
		engine.awaitTheRequests(1);
		engine.startUntilTheHeldRequest(aSequence(RUN));
		disk = DiskWithoutWrites.refuseEachWrite();

		engine.letTheHeldRequestGoOn();

		for (RunEndReport end : engine.awaitTheEnds(2)) {
			assertEquals(RunEndState.FAILED, end.state(), "the run " + end.run());
			assertEquals("saved-data-not-usable", end.errors().getFirst().code(), "the run " + end.run());
		}
	}

	/// Core asks this before each turn, also when no write failed before.
	@Test
	void canWriteGivesFalseOnlyWhileTheDiskIsFull() {
		assertTrue(engine.canWrite(), "before the full disk");

		disk = DiskWithoutWrites.refuseEachWrite();
		assertFalse(engine.canWrite(), "on the full disk");
		assertFalse(engine.canWrite(), "on the full disk, for the second time");

		disk.close();
		assertTrue(engine.canWrite(), "with free space again");
	}

	@Test
	void startCompletesTheNextRunWhenTheDiskHasFreeSpaceAfterARunFailed() {
		engine.startUntilTheHeldRequest(aSequence(RUN));
		disk = DiskWithoutWrites.refuseEachWrite();
		engine.letItEnd();
		assertFalse(engine.canWrite(), "on the full disk");
		disk.close();
		assertTrue(engine.canWrite(), "with free space again");

		engine.start(aSequence(OTHER_RUN));

		RunEndReport next = engine.awaitTheEnds(2).getLast();
		assertEquals(OTHER_RUN, next.run());
		assertEquals(RunEndState.COMPLETED, next.state());
	}

	/// Core gives its answer again each second, so the run only waits for the disk.
	@Test
	void answerThrowsAndKeepsTheSavedRunForTheNextAnswerWhenTheDiskRefusesEachWrite() {
		engine.startUntilTheHeldRequest(aSequence(RUN));
		Path files = WorkingFileCopy.of(dataDirectory, copies).directory();
		try (EngineWithAWorkingFile next = engine.nextProcess(files)) {
			next.savedRuns();
			disk = DiskWithoutWrites.refuseEachWrite();

			assertThrows(WorkingFileException.class, () -> next.answer(RUN, new Continue()));

			disk.close();
			assertEquals(List.of(), next.requests(), "the requests after the first answer");
			assertEquals(List.of(), next.reports().ended(), "the ends after the first answer");
			assertTrue(DataDirectoryFiles.hold(files, RUN), "the file has the run after the first answer");

			next.answer(RUN, new Continue());

			assertEquals(RunEndState.COMPLETED, next.awaitTheEnd().state());
			assertEquals(List.of("GET /held", "POST /reports"), next.requests(), "the requests after the 2 answers");
		}
	}

	private JobMessage aSequence(String run) {
		return WorkflowFixture.withOrder(new Step("getTickets_1"), new Step("getCI_1"), new Step("sendReport_1"))
			.withNode("getTickets_1", NodeFixture.getOf(engine.url() + "/tickets"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH))
			.withNode("sendReport_1",
					"{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + engine.url() + "/reports\" }")
			.jobMessage(run, TenantId.of("acme"));
	}

}
