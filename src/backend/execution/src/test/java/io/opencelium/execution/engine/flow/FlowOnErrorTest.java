package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.ProcessStopReason;
import io.opencelium.execution.testsupport.fixture.FlowFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The flow after a failed request that the OpenCelium user accepts.
 * <ul>
 * <li>The node is failed, and the next entry of its list starts. In a Parallel, this is the next entry of its branch.</li>
 * <li>Without another reason, the run is completed, and it has the error of each such node.</li>
 * <li>A run that stops for another reason has its usual end state. A node that fails after the stop is failed, and its next
 * entry does not start.</li>
 * <li>The errors of these nodes have a list of their own, in the order in which the nodes ended. The limit of 100 errors
 * applies to both lists together and cuts this list first, so it never hides the reason of a failed run.</li>
 * </ul>
 * A fake executes the nodes, and it holds a node open until the test lets it end.
 */
@Timeout(60)
class FlowOnErrorTest {

	/**
	 * <pre>
	 * parallel_1    branch 0: notify_1, archive_1    branch 1: closeTicket_1, countTicket_1
	 * sendReport_1
	 * </pre>
	 */
	private static final List<OrderEntry> PARALLEL = List.of(
			new Parallel("parallel_1",
					List.of(List.of(new Step("notify_1"), new Step("archive_1")),
							List.of(new Step("closeTicket_1"), new Step("countTicket_1")))),
			new Step("sendReport_1"));

	private static final List<OrderEntry> SEQUENCE = List.of(new Step("createCI_1"), new Step("notify_1"),
			new Step("archive_1"));

	private final FlowFixture flow = new FlowFixture();

	private final StopSign stop = flow.stopSign();

	@ParameterizedTest(name = "{0}")
	@MethodSource("failures")
	void walkStartsTheNextEntryAndGivesCompletedWithTheErrorWhenANodeContinues(String failure, Integer statusCode,
			ReportedError error) throws Exception {
		flow.nodes().with("createCI_1", () -> new NodeOutcome.FailedAndContinues(statusCode, error));

		FlowEnd end = flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(), List.of(error)), end);
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed " + statusCode,
				"node-started notify_1", "node-ended notify_1 done 200"), flow.steps());
	}

	static Stream<Arguments> failures() {
		return Stream.of(arguments("the status code 404", 404, statusCode404("createCI_1")),
				arguments("a timeout, without a status code", null, new ReportedError("createCI_1",
						"/draft/nodes/createCI_1", "timeout", null, "The external system gave no response in time.")));
	}

	@Test
	void walkExecutesEachEntryAndGivesTheErrorsInTheirOrderWhenEachNodeContinues() throws Exception {
		SEQUENCE.forEach(entry -> continueAfter404(entry.alias()));

		FlowEnd end = flow.walk(SEQUENCE);

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(),
				List.of(statusCode404("createCI_1"), statusCode404("notify_1"), statusCode404("archive_1"))), end);
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 404", "node-started notify_1",
				"node-ended notify_1 failed 404", "node-started archive_1", "node-ended archive_1 failed 404"),
				flow.steps());
	}

	/** The other branch is open until the branch of the failed node ended, so it shows no effect of the failure. */
	@Test
	void walkContinuesTheBranchOfTheNodeAndTheEntryAfterTheParallelWhenANodeOfABranchContinues() throws Exception {
		StopPoint failing = holdBefore404("notify_1");
		StopPoint other = flow.nodes().hold("closeTicket_1");

		flow.start(PARALLEL);
		flow.awaitOpen(failing, other);
		failing.letItGoOnToItsEnd();
		flow.awaitTheWait();
		assertEquals(List.of("node-ended notify_1 failed 404", "node-started archive_1", "node-ended archive_1 done 200"),
				flow.stepsAfterTheOpenPoints(), "the steps of the branch of the failed node");
		other.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(), List.of(statusCode404("notify_1"))), flow.end());
		assertEquals(
				List.of("node-ended closeTicket_1 done 200", "node-started countTicket_1",
						"node-ended countTicket_1 done 200", "node-started sendReport_1", "node-ended sendReport_1 done 200"),
				flow.stepsAfterTheOpenPoints().stream().skip(3).toList(), "the later steps");
	}

	/** The branch that comes last in the workflow has the failure that comes first. */
	@Test
	void walkGivesTheErrorsInTheOrderOfTheEndsWhenNodesOf2BranchesContinue() throws Exception {
		StopPoint last = holdBefore404("notify_1");
		StopPoint first = holdBefore404("closeTicket_1");

		flow.start(PARALLEL);
		flow.awaitOpen(last, first);
		first.letItGoOnToItsEnd();
		last.letItGoOn();

		assertEquals(
				new FlowEnd(RunEndState.COMPLETED, List.of(),
						List.of(statusCode404("closeTicket_1"), statusCode404("notify_1"))),
				flow.end());
	}

	@Test
	void walkFailsTheRunWithOnlyTheErrorOfTheLaterNodeAsTheReasonWhenItDoesNotContinue() throws Exception {
		continueAfter404("createCI_1");
		flow.nodes().with("notify_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("notify_1"))));

		FlowEnd end = flow.walk(SEQUENCE);

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("notify_1")),
				List.of(statusCode404("createCI_1"))), end);
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed 404", "node-started notify_1",
				"node-ended notify_1 failed 404"), flow.steps());
	}

	@Test
	void walkDoesNotStartTheNextEntryWhenTheNodeFailsAfterTheErrorOfAnotherBranch() throws Exception {
		StopPoint continuing = holdBefore404("notify_1");
		StopPoint stopping = flow.nodes()
			.hold("closeTicket_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("closeTicket_1"))));

		flow.start(PARALLEL);
		flow.awaitOpen(continuing, stopping);
		stopping.letItGoOnToItsEnd();
		continuing.letItGoOn();

		assertEquals(
				new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1")),
						List.of(statusCode404("notify_1"))),
				flow.end());
		assertEquals(List.of("node-ended closeTicket_1 failed 404", "node-ended notify_1 failed 404"),
				flow.stepsAfterTheOpenPoints());
	}

	/** The accepted failure comes first here, and the error that stops the run comes after it. */
	@Test
	void walkGivesOnlyTheErrorOfTheStopAsTheReasonWhenAnotherBranchFailsAfterTheNode() throws Exception {
		StopPoint continuing = holdBefore404("notify_1");
		StopPoint stopping = flow.nodes()
			.hold("closeTicket_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("closeTicket_1"))));

		flow.start(PARALLEL);
		flow.awaitOpen(continuing, stopping);
		continuing.letItGoOnToItsEnd();
		stopping.letItGoOn();

		assertEquals(
				new FlowEnd(RunEndState.FAILED, List.of(statusCode404("closeTicket_1")),
						List.of(statusCode404("notify_1"))),
				flow.end());
	}

	@Test
	void walkGivesStoppedWithTheErrorAndDoesNotStartTheNextEntryWhenTheUserStopsTheRunDuringTheNode() throws Exception {
		StopPoint open = holdBefore404("createCI_1");

		flow.start(SEQUENCE);
		flow.awaitOpen(open);
		stop.stopByUser();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(), List.of(statusCode404("createCI_1"))), flow.end());
		assertEquals(List.of("node-ended createCI_1 failed 404"), flow.stepsAfterTheOpenPoints());
	}

	/** The stop prevents nothing, so the run has the state of its usual end. */
	@Test
	void walkGivesCompletedWithTheErrorWhenTheUserStopsTheRunDuringTheNodeAndItIsTheLastEntry() throws Exception {
		StopPoint last = holdBefore404("createCI_1");

		flow.start(List.of(new Step("createCI_1")));
		flow.awaitOpen(last);
		stop.stopByUser();
		last.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(), List.of(statusCode404("createCI_1"))), flow.end());
	}

	@Test
	void walkGivesOnlyTheProcessAsTheReasonWhenTheProcessStopsTheRunAfterTheNode() throws Exception {
		continueAfter404("createCI_1");
		StopPoint open = flow.nodes().hold("notify_1");

		flow.start(SEQUENCE);
		flow.awaitOpen(open);
		stop.stopByProcess(ProcessStopReason.PROCESS_ENDED);
		open.letItGoOn();

		assertFailedWith("process-ended", flow.end());
		assertEquals(List.of("node-ended notify_1 done 200"), flow.stepsAfterTheOpenPoints());
	}

	@Test
	void endWithOpenNodesGivesOnlyTheProcessAsTheReasonWhenANodeContinuedAndAnotherOneIsOpen() throws Exception {
		continueAfter404("createCI_1");
		StopPoint open = flow.nodes().hold("notify_1");

		flow.start(SEQUENCE);
		flow.awaitOpen(open);
		stop.stopByProcess(ProcessStopReason.PROCESS_ENDED);
		FlowEnd end = stop.endWithOpenNodes();
		open.letItGoOn();

		assertFailedWith("process-ended", end);
	}

	@Test
	void walkGivesOnlyTheInternalErrorAsTheReasonWhenALaterNodeHasADefect() throws Exception {
		continueAfter404("createCI_1");
		flow.nodes().with("notify_1", () -> {
			throw new IllegalStateException("A defect of the test.");
		});

		FlowEnd end = flow.walk(SEQUENCE);

		assertFailedWith("internal-error", end);
		assertEquals("notify_1", end.errors().getFirst().alias());
	}

	/** An internal error after the last node, for example in the report of the end. */
	@Test
	void endWithADefectGivesOnlyTheDefectAsTheReasonWhenANodeContinued() throws Exception {
		continueAfter404("createCI_1");
		flow.walk(SEQUENCE);

		FlowEnd end = stop.endWithADefect(new ReportedError(null, null, "internal-error", null, "A defect of the test."));

		assertFailedWith("internal-error", end);
	}

	@Test
	void walkGivesTheReasonAndTheFirst99OtherErrorsWhen100NodesContinueBeforeTheReason() throws Exception {
		List<String> continued = aliases(100);
		continued.forEach(this::continueAfter404);
		flow.nodes().with("notify_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("notify_1"))));

		FlowEnd end = flow.walk(sequenceOf(continued, "notify_1"));

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("notify_1")),
				continued.subList(0, 99).stream().map(FlowFixture::statusCode404).toList()), end);
	}

	@Test
	void walkGivesTheFirst100ErrorsAndEachFailedNodeWhen101NodesContinue() throws Exception {
		List<String> continued = aliases(101);
		continued.forEach(this::continueAfter404);

		FlowEnd end = flow.walk(sequenceOf(continued, "notify_1"));

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(),
				continued.subList(0, 100).stream().map(FlowFixture::statusCode404).toList()), end);
		assertEquals(continued.stream().map(alias -> "node-ended " + alias + " failed 404").toList(),
				flow.steps().stream().filter(step -> step.endsWith(" failed 404")).toList());
	}

	@Test
	void walkGivesEachErrorAndTheNumbersOfTheRequestsWhenANodeWithADividedListContinues() throws Exception {
		List<ReportedError> errors = List.of(aFailedRequest(0, null, List.of()), aFailedRequest(2, 57, List.of()));
		flow.nodes()
			.with("createCI_1", () -> new NodeOutcome.FailedAndContinues(null, errors, 0, new RequestCounts(3, 1, 2)));

		FlowEnd end = flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(), errors), end);
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed null requests 3 1 2",
				"node-started notify_1", "node-ended notify_1 done 200"), flow.steps());
	}

	@Test
	void walkFailsTheRunWithEachErrorAndTheNumbersOfTheRequestsWhenANodeWithADividedListStops() throws Exception {
		List<ReportedError> errors = List.of(aFailedRequest(0, null, List.of()), aFailedRequest(2, 57, List.of()));
		flow.nodes().with("createCI_1", () -> new NodeOutcome.Failed(null, errors, 0, new RequestCounts(3, 1, 2)));

		FlowEnd end = flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertEquals(new FlowEnd(RunEndState.FAILED, errors), end);
		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 failed null requests 3 1 2"),
				flow.steps());
	}

	@Test
	void walkReportsTheNumbersOfTheRequestsWhenEachRequestOfADividedListSucceeds() throws Exception {
		flow.nodes().with("createCI_1", () -> new NodeOutcome.Done(null, 0, new RequestCounts(3, 3, 0)));
		flow.nodes().with("notify_1", () -> new NodeOutcome.Done(null, 0, new RequestCounts(0, 0, 0)));

		flow.walk(List.of(new Step("createCI_1"), new Step("notify_1")));

		assertEquals(List.of("node-started createCI_1", "node-ended createCI_1 done null requests 3 3 0",
				"node-started notify_1", "node-ended notify_1 done null requests 0 0 0"), flow.steps());
	}

	@Test
	void walkReportsTheNumbersOfTheRequestsWhenTheStopEndsADividedListWithoutAFailedRequest() throws Exception {
		StopPoint open = flow.nodes()
			.hold("createCI_1", () -> new NodeOutcome.Stopped(null, 0, new RequestCounts(3, 1, 0)));

		flow.start(SEQUENCE);
		flow.awaitOpen(open);
		stop.stopByUser();
		open.letItGoOn();

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of()), flow.end());
		assertEquals(List.of("node-ended createCI_1 stopped null requests 3 1 0"), flow.stepsAfterTheOpenPoints());
	}

	@Test
	void walkGivesTheRoundTheRequestAndTheElementInEachErrorWhenANodeWithADividedListContinuesInALoop()
			throws Exception {
		flow.loops().with("loop_1", 2);
		flow.nodes()
			.with("createCI_1", List.of(1), () -> new NodeOutcome.FailedAndContinues(null,
					List.of(aFailedRequest(0, null, List.of()), aFailedRequest(2, 57, List.of())), 0,
					new RequestCounts(3, 1, 2)));

		FlowEnd end = flow.walk(List.of(new Loop("loop_1", List.of(new Step("createCI_1")))));

		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(),
				List.of(aFailedRequest(0, null, List.of(1)), aFailedRequest(2, 57, List.of(1)))), end);
		assertEquals(List.of("node-ended createCI_1 done 200 loop_1[0]",
				"node-ended createCI_1 failed null requests 3 1 2 loop_1[1]"),
				flow.steps().stream().filter(step -> step.startsWith("node-ended createCI_1")).toList());
	}

	@Test
	void walkGivesTheReasonAndTheFirst99OtherErrorsWhen1NodeContinuesWith100Errors() throws Exception {
		List<ReportedError> errors = IntStream.range(0, 100)
			.mapToObj(request -> aFailedRequest(request, null, List.of()))
			.toList();
		flow.nodes()
			.with("createCI_1",
					() -> new NodeOutcome.FailedAndContinues(null, errors, 0, new RequestCounts(150, 0, 150)));
		flow.nodes().with("notify_1", () -> new NodeOutcome.Failed(404, List.of(statusCode404("notify_1"))));

		FlowEnd end = flow.walk(SEQUENCE);

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("notify_1")), errors.subList(0, 99)), end);
	}

	private static ReportedError aFailedRequest(int request, @Nullable Integer element, List<Integer> rounds) {
		return new ReportedError("createCI_1", "/draft/nodes/createCI_1", "status-code", null, null, null, null, null,
				404, null, "The external system gave the status code 404.", rounds, request, element);
	}

	private void continueAfter404(String alias) {
		flow.nodes().with(alias, () -> new NodeOutcome.FailedAndContinues(404, statusCode404(alias)));
	}

	/** @return the point that holds the node open; after it, the node gets the status code 404 and continues */
	private StopPoint holdBefore404(String alias) {
		return flow.nodes().hold(alias, () -> new NodeOutcome.FailedAndContinues(404, statusCode404(alias)));
	}

	private static void assertFailedWith(String reason, FlowEnd end) {
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of(reason), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(List.of(statusCode404("createCI_1")), end.acceptedErrors());
	}

	private static List<String> aliases(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(i -> "createCI_" + i).toList();
	}

	/** @return the order of the nodes, with 1 more node at its end */
	private static List<OrderEntry> sequenceOf(List<String> aliases, String last) {
		return Stream.concat(aliases.stream(), Stream.of(last)).<OrderEntry>map(Step::new).toList();
	}

}
