package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;

import static io.opencelium.execution.engine.ProcessStopReason.PROCESS_ENDED;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The end state and the 2 lists of errors at the end of a run, also after an internal error outside the walk. A stop that
 * prevented nothing does not change the end state. The error of a node that continued is never a reason, also when the
 * same node has a reason in another round.
 */
class StopSignTest {

	private static final ReportedError DEFECT = new ReportedError(null, null, "internal-error", null, null, null, "e-1",
			"The engine has a defect.");

	private final StopSign stop = new StopSign();

	@Test
	void endWithADefectGivesStoppedWithBothErrorsWhenTheStopPreventedAnEntry() {
		stop.stopByUser();
		stop.preventsTheNextEntry();
		stop.fail(List.of(statusCode404("notify_1")));

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode404("notify_1"), DEFECT)),
				stop.endWithADefect(DEFECT));
	}

	@Test
	void endWithADefectGivesFailedWhenTheStopPreventedNothing() {
		stop.stopByUser();

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(DEFECT)), stop.endWithADefect(DEFECT));
	}

	@Test
	void endWithADefectGivesFailedWhenNobodyStoppedTheRun() {
		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(DEFECT)), stop.endWithADefect(DEFECT));
	}

	@Test
	void endWithADefectGivesOnlyTheDefectAsTheReasonWhenANodeContinuedInARound() {
		stop.addAcceptedError(statusCode404("createCI_1", List.of(1)));

		assertEquals(
				new FlowEnd(RunEndState.FAILED, List.of(DEFECT), List.of(statusCode404("createCI_1", List.of(1)))),
				stop.endWithADefect(DEFECT));
	}

	@Test
	void endGivesEachErrorOfANodeInItsOwnListWhenTheNodeContinuedInARoundAndFailedTheRunInALaterRound() {
		stop.addAcceptedError(statusCode404("createCI_1", List.of(1)));
		stop.fail(List.of(statusCode404("createCI_1", List.of(2))));

		assertEquals(new FlowEnd(RunEndState.FAILED, List.of(statusCode404("createCI_1", List.of(2))),
				List.of(statusCode404("createCI_1", List.of(1)))), stop.end());
	}

	/** The reasons alone can come to 101 errors, because the end of the process is 1 more. */
	@Test
	void endWithOpenNodesGives100ErrorsInBothListsTogetherWhenManyNodesFailAfterTheEndOfTheProcess() {
		stop.stopByProcess(PROCESS_ENDED);
		stop.fail(errorsOfNodes(98));
		stop.addAcceptedError(statusCode404("createCI_1", List.of(0)));
		stop.addAcceptedError(statusCode404("createCI_1", List.of(1)));

		FlowEnd withSpaceFor1 = stop.endWithOpenNodes();
		assertEquals("process-ended", withSpaceFor1.errors().getFirst().code());
		assertEquals(99, withSpaceFor1.errors().size(), "the number of the reasons");
		assertEquals(List.of(statusCode404("createCI_1", List.of(0))), withSpaceFor1.acceptedErrors());

		stop.fail(errorsOfNodes(2));

		FlowEnd withoutSpace = stop.endWithOpenNodes();
		assertEquals(100, withoutSpace.errors().size(), "the number of the reasons");
		assertEquals(List.of(), withoutSpace.acceptedErrors());
	}

	private static List<ReportedError> errorsOfNodes(int number) {
		return IntStream.range(0, number).mapToObj(i -> statusCode404("notify_" + i)).toList();
	}

}
