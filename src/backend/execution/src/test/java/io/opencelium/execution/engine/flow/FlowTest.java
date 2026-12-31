package io.opencelium.execution.engine.flow;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.assertion.NodeAssertions;
import io.opencelium.execution.testsupport.fake.FakeConditions;
import io.opencelium.execution.testsupport.fake.FakeLoops;
import io.opencelium.execution.testsupport.fake.FakeNodes;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.FlowFixture;

import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The flow executes the nodes of an order in sequence, and it reports the start and the end of each one:
 * <ul>
 * <li>A node starts only after the end of the node before it. At the end of the order, the run is completed.</li>
 * <li>After a node with an error, no later node starts. The run is failed with each error of this node.</li>
 * <li>A node that fails with an exception or with an error of the JVM is an internal error. The run is failed with
 * {@code internal-error} at this node, and the error has an ID of its own. The application log has the ID, the run ID, and
 * the class and the lines of the exception, but never its text, which can hold a value.</li>
 * </ul>
 * A fake executes the nodes, so no request goes out.
 */
class FlowTest {

	private static final String RUN = "r-81f2";

	private static final List<OrderEntry> ORDER = List.of(new Step("getTickets_1"), new Step("createCI_1"),
			new Step("notify_1"));

	private final RecordedReports reports = new RecordedReports();

	private final FakeNodes nodes = new FakeNodes(reports);

	@Test
	void walkCompletesTheRunAndReportsEachNodeInSequenceWhenEachNodeIsDone() {
		nodes.with("createCI_1", () -> new NodeOutcome.Done(201));

		FlowEnd end = walk(ORDER);

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), end);
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started createCI_1",
				"node-ended createCI_1 done 201", "node-started notify_1", "node-ended notify_1 done 200"), reports.steps());
		assertEquals(Set.of(RUN), reports.runsOfTheSteps());
	}

	/** An OpenCelium user sees the node as running during its request, and the node before it as done. */
	@Test
	void walkReportsTheEndOfTheNodeBeforeItAndItsStartWhenANodeExecutes() {
		walk(ORDER);

		assertEquals(List.of("node-started getTickets_1"), nodes.stepsBefore("getTickets_1"));
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started createCI_1"),
				nodes.stepsBefore("createCI_1"));
	}

	@Test
	void walkCompletesTheRunWithoutAReportOfANodeWhenTheOrderIsEmpty() {
		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of()), walk(List.of()));
		assertEquals(List.of(), reports.steps());
	}

	@Test
	void walkFailsTheRunWithTheErrorOfTheNodeAndStartsNoLaterNodeWhenARequestGets404() {
		ReportedError error = new ReportedError("createCI_1", "/draft/nodes/createCI_1", "status-code", null, null, 404,
				null, "The external system gave the status code 404.");
		nodes.with("createCI_1", () -> new NodeOutcome.Failed(404, List.of(error)));

		FlowEnd end = walk(ORDER);

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(error)), end);
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started createCI_1",
				"node-ended createCI_1 failed 404"), reports.steps());
	}

	@Test
	void walkFailsTheRunWithEachErrorOfTheNodeWhen2FieldsOfTheFirstNodeAreIncorrect() {
		ReportedError title = missingValue("title");
		ReportedError team = missingValue("team");
		nodes.with("getTickets_1", () -> new NodeOutcome.Failed(null, List.of(title, team)));

		FlowEnd end = walk(ORDER);

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(title, team)), end);
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 failed null"), reports.steps());
	}

	/** The text of each exception has a value of the run. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("defects")
	void walkFailsTheRunWithAnInternalErrorAtTheNodeAndStartsNoLaterNodeWhenTheExecutionThrows(
			Supplier<NodeOutcome> defect) {
		nodes.with("createCI_1", defect);

		FlowEnd end = walk(ORDER);

		assertEquals(RunEndState.FAILED, end.state());
		assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 internal-error");
		assertFalse(errorIdOf(end).isBlank(), "a blank error ID");
		assertEquals(List.of("node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started createCI_1",
				"node-ended createCI_1 failed null"), reports.steps());
	}

	static Stream<Named<Supplier<NodeOutcome>>> defects() {
		return Stream.of(Named.of("an exception", () -> {
			throw new IllegalStateException("The title is " + NodeAssertions.HIDDEN + ".");
		}), Named.of("not sufficient memory", () -> {
			throw new OutOfMemoryError("No space for " + NodeAssertions.HIDDEN + ".");
		}), Named.of("not sufficient space on the stack", () -> {
			throw new StackOverflowError("The value " + NodeAssertions.HIDDEN + " is too deep.");
		}));
	}

	@Test
	void walkGivesEachInternalErrorAnErrorIdOfItsOwnWhen2RunsFailAtTheSameDefect() {
		Supplier<NodeOutcome> defect = () -> {
			throw new IllegalStateException("A defect.");
		};

		FlowEnd first = walk(ORDER, new FakeNodes(reports).with("getTickets_1", defect));
		FlowEnd second = walk(ORDER, new FakeNodes(reports).with("getTickets_1", defect));

		assertNotEquals(errorIdOf(first), errorIdOf(second));
	}

	/** Each logger writes each level here. */
	@Test
	void theLogHasTheErrorIdTheRunAndTheLinesOfTheExceptionWithoutItsTextWhenANodeThrows(@TempDir Path backend)
			throws Exception {
		String value = "Value-" + UUID.randomUUID();

		List<String> errorIdAndLines = RecordedLog.linesOf(DefectWithAValue.class, value, backend);

		String errorId = errorIdAndLines.getFirst();
		String log = String.join("\n", errorIdAndLines.subList(1, errorIdAndLines.size()));
		assertAll(() -> assertTrue(log.contains(errorId), "the error ID in the log"),
				() -> assertTrue(log.contains(RUN), "the run ID in the log"),
				() -> assertTrue(log.contains("java.lang.IllegalStateException"), "the class of the exception in the log"),
				() -> assertTrue(log.contains("DefectWithAValue") && log.contains("FlowTest.java:"),
						"a line of the exception in the log"),
				() -> assertFalse(log.contains(value), "the text of the exception in the log"));
	}

	/**
	 * Executes a node that fails with the value in the text of its exception and of the cause. It gives the error ID, and
	 * then each line of the log. It is public, because the test makes it by its name.
	 */
	public static final class DefectWithAValue implements Function<String, List<String>> {

		@Override
		public List<String> apply(String value) {
			FlowEnd end = walk(ORDER, new FakeNodes(new RecordedReports()).with("getTickets_1", () -> fail(value)));
			return Stream.concat(Stream.of(errorIdOf(end)), RecordedLog.lines().stream()).toList();
		}

		private static NodeOutcome fail(String value) {
			throw new IllegalStateException("The title is " + value + ".", new IllegalArgumentException(value));
		}

	}

	private static ReportedError missingValue(String field) {
		return new ReportedError("getTickets_1", "/draft/nodes/getTickets_1/request/body/" + field, "missing-value", null,
				"no-place", null, null, "The field has no value.");
	}

	private static String errorIdOf(FlowEnd end) {
		assertEquals(1, end.errors().size(), "the number of the errors");
		String errorId = end.errors().getFirst().errorId();
		assertTrue(errorId != null, "no error ID");
		return errorId;
	}

	private FlowEnd walk(List<OrderEntry> order) {
		return walk(order, nodes, reports);
	}

	private static FlowEnd walk(List<OrderEntry> order, FakeNodes nodes) {
		return walk(order, nodes, new RecordedReports());
	}

	private static FlowEnd walk(List<OrderEntry> order, FakeNodes nodes, RecordedReports reports) {
		return new Flow(RUN, nodes, new FakeConditions(), new FakeLoops(), reports, Thread.ofVirtual().factory(),
				new StopSign(), FlowFixture.NO_CONNECTORS)
			.walk(order);
	}

}
