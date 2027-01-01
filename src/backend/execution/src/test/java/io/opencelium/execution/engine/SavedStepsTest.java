package io.opencelium.execution.engine;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A crash can come after each write, and a process that continues a run skips what the file shows as done. So each test reads
/// a copy of the files from the moment of the crash. The external system gives each request the ID of the same object.
@Timeout(60)
class SavedStepsTest {

	private static final int MANY_ROUNDS = 1000;

	private final String object = "Object-" + UUID.randomUUID();

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory);
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": \"%s\" }".formatted(object))));
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	@Test
	void theFileHoldsTheEndOfANodeAndItsValueWhenTheNextNodeStarts() {
		AtomicReference<WorkingFileCopy> atTheStart = new AtomicReference<>();
		engine.reports().atTheStartOfTheNode("sendReport_1", () -> atTheStart.set(copy()));

		engine.startUntilTheHeldRequest(twoNodes().jobMessage());

		assertFalse(atTheStart.get().entriesOf("getCI_1").isEmpty(), "the steps of the first node");
		assertEquals(1, valuesIn(atTheStart.get()), "the values of the first node");
	}

	@Test
	void theFileNeverHoldsTheEndOfANodeWithoutItsValueWhenTheProcessCrashesAfterAWrite() {
		AtomicReference<WorkingFileCopy> beforeTheEnd = new AtomicReference<>();
		engine.duringTheRequestTo("/objects", () -> beforeTheEnd.set(copy()));
		engine.startUntilTheHeldRequest(twoNodes().jobMessage());

		List<List<Object>> stepsBeforeTheEnd = readableEntriesOfTheFirstNode(beforeTheEnd.get());
		List<WorkingFileCopy> crashes = copy().afterEachWrite(copies);
		// The first write that changes the steps after the answer is the end, also when it has no value.
		List<WorkingFileCopy> crashesWithTheEnd = crashes.subList(beforeTheEnd.get().writes(), crashes.size())
			.stream()
			.filter(crash -> !readableEntriesOfTheFirstNode(crash).equals(stepsBeforeTheEnd))
			.toList();
		assertFalse(crashesWithTheEnd.isEmpty(), "the crashes after the end of the first node");
		crashesWithTheEnd.forEach(crash -> assertEquals(1, valuesIn(crash), "the values of the ended node"));
	}

	@Test
	void theFileHoldsOnlyTheValueOfTheOpenRoundAndEachStepWhenALoopHas1000Rounds() {
		AtomicInteger rounds = new AtomicInteger();
		AtomicReference<WorkingFileCopy> inRound500 = new AtomicReference<>();
		engine.reports().atTheStartOfTheNode("if_1", () -> {
			if (rounds.incrementAndGet() == 500) {
				inRound500.set(copy());
			}
		});

		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("getCI_1"), new If("if_1", List.of(), List.of()))),
					new Step("sendReport_1"))
			.withVariable("tickets", IntStream.range(0, MANY_ROUNDS).boxed().toList())
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.tickets}\" }")
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + "/objects"))
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": \"{#getCI_1.rs.body.$.id} exists\" }")
			.withNode("sendReport_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH))
			.jobMessage());

		assertEquals(1, valuesIn(inRound500.get()), "the values during round 500");
		WorkingFileCopy afterTheLoop = copy();
		assertEquals(0, valuesIn(afterTheLoop), "the values after the LOOP");
		int steps = afterTheLoop.entriesOf("getCI_1").size();
		assertTrue(steps >= MANY_ROUNDS, "1 step or more for each round, but the file has " + steps);
	}

	@Test
	void theFileKeepsTheValueOfEachRoundWhenANodeAfterTheLoopReadsIt() {
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("getCI_1"))), new Step("sendReport_1"))
			.withVariable("tickets", List.of(1, 2, 3, 4, 5))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.tickets}\" }")
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + "/objects"))
			.withNode("sendReport_1", reportWith("{#getCI_1[*].rs.body.$.id}"))
			.jobMessage());

		assertEquals(5, valuesIn(copy()), "the values for the node after the LOOP");
	}

	/// 1 node, so that no later write finds the failure.
	@Test
	void theRunFailsWhenTheFileDoesNotGetTheEndOfItsLastNode() {
		engine.duringTheRequestTo("/objects", engine::letEachWriteFail);

		engine.start(WorkflowFixture.withOrder(new Step("getCI_1"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + "/objects"))
			.jobMessage());

		assertEquals(RunEndState.FAILED, engine.letItEnd().state());
	}

	private WorkflowFixture twoNodes() {
		return WorkflowFixture.withOrder(new Step("getCI_1"), new Step("sendReport_1"))
			.withNode("getCI_1", NodeFixture.getOf(engine.url() + "/objects"))
			.withNode("sendReport_1", reportWith("{#getCI_1.rs.body.$.id}"));
	}

	/// The last node of each run. The external system holds its request.
	private String reportWith(String value) {
		return """
				{ "type": "request", "method": "POST", "url": "%s%s", "request": { "body": { "objects": "%s" } } }"""
			.formatted(engine.url(), EngineWithAWorkingFile.HELD_PATH, value);
	}

	private WorkingFileCopy copy() {
		return WorkingFileCopy.of(dataDirectory, copies);
	}

	private long valuesIn(WorkingFileCopy copy) {
		return copy.savedValues(RUN, engine.runKey()).stream().filter(value -> value.contains(object)).count();
	}

	private static List<List<Object>> readableEntriesOfTheFirstNode(WorkingFileCopy copy) {
		return copy.entriesOf("getCI_1")
			.stream()
			.map(row -> row.stream().filter(value -> value != null && !(value instanceof byte[])).toList())
			.toList();
	}

}
