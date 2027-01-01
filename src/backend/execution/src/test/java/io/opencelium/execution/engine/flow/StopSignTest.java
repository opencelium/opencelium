package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.execution.testsupport.fake.MovedClock;

import static io.opencelium.execution.engine.ProcessStopReason.DATABASE_LOST;
import static io.opencelium.execution.engine.ProcessStopReason.PROCESS_ENDED;
import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StopSignTest {

	private static final ReportedError DEFECT = new ReportedError(null, null, "internal-error", null, null, null, "e-1",
			"The engine has a defect.");

	private final StopSign stop = new StopSign();

	/** The next process finds the stop of the user in the run record. An end now would hide the nodes that did not execute. */
	@Test
	void leavesTheRunOpenStaysTrueWhenAnotherReasonComesAfterTheEndOfTheFlow() {
		stop.stopByProcess(PROCESS_ENDED);
		stop.preventsTheNextEntry();
		stop.end();

		stop.stopByUser();
		stop.stopByProcess(DATABASE_LOST);

		assertTrue(stop.leavesTheRunOpen());
	}

	/** An end of the run now would show a node without an end, although its request did not go out. */
	@Test
	void leavesTheRunOpenGivesTrueWhenTheUserStopsTheRunAfterANodeGotNoEnd() {
		stop.stopByProcess(PROCESS_ENDED);
		boolean leftOpen = stop.leavesTheNodeOpen();

		stop.stopByUser();
		stop.end();

		assertTrue(leftOpen, "the node gets no end");
		assertTrue(stop.leavesTheRunOpen());
	}

	/** The next process reads this error from the working file, and it then ends the run as failed. */
	@Test
	void leavesTheRunOpenGivesTrueWhenANodeFailsAfterAnotherNodeGotNoEnd() {
		stop.stopByProcess(PROCESS_ENDED);
		stop.leavesTheNodeOpen();

		stop.fail(List.of(statusCode404("notify_1")));
		stop.end();

		assertTrue(stop.leavesTheRunOpen());
	}

	/** The thread of a run that came to its end can still give the report, when the end of the process starts. */
	@Test
	void leavesTheRunOpenGivesFalseWhenTheProcessEndsAfterTheEndOfTheFlow() {
		stop.end();

		stop.stopByProcess(PROCESS_ENDED);
		stop.preventsTheNextEntry();

		assertFalse(stop.leavesTheRunOpen());
	}

	@Test
	void leavesTheRunOpenStaysTrueWhenTheUserStopsARunThatTheEndOfTheProcessKeptFromItsStart() {
		stop.stopByProcess(PROCESS_ENDED);
		stop.endBeforeTheFlow(List.of());

		stop.stopByUser();

		assertTrue(stop.leavesTheRunOpen());
	}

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

	/** The reasons alone can come to 101 errors, because the loss of the database is 1 more. */
	@Test
	void endGives100ErrorsInBothListsTogetherWhenManyNodesFailAfterTheLossOfTheDatabase() {
		stop.stopByProcess(DATABASE_LOST);
		stop.preventedTheResultOfANode();
		stop.fail(errorsOfNodes(98));
		stop.addAcceptedError(statusCode404("createCI_1", List.of(0)));
		stop.addAcceptedError(statusCode404("createCI_1", List.of(1)));

		FlowEnd withSpaceFor1 = stop.end();
		assertEquals("database-lost", withSpaceFor1.errors().getFirst().code());
		assertEquals(99, withSpaceFor1.errors().size(), "the number of the reasons");
		assertEquals(List.of(statusCode404("createCI_1", List.of(0))), withSpaceFor1.acceptedErrors());

		stop.fail(errorsOfNodes(2));

		FlowEnd withoutSpace = stop.end();
		assertEquals(100, withoutSpace.errors().size(), "the number of the reasons");
		assertEquals(List.of(), withoutSpace.acceptedErrors());
	}

	/** The failed node can be the last entry of the run, and then the stop prevents no entry. */
	@Test
	void endGivesStoppedWithTheErrorWhenTheStopOfTheUserPreventedOnlyTheNextRequestOfANode() {
		stop.stopByUser();
		boolean prevented = stop.ofTheRequests().preventsTheNextRequest();
		stop.addAcceptedError(statusCode404("createTickets_1"));

		assertTrue(prevented, "the stop prevents the next request");
		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(), List.of(statusCode404("createTickets_1"))), stop.end());
	}

	@Test
	void endGivesStoppedWithTheErrorWhenTheStopPreventedTheNextRequestOfANodeThatFailsTheRun() {
		stop.stopByUser();
		stop.ofTheRequests().preventsTheNextRequest();
		stop.fail(List.of(statusCode404("createTickets_1")));

		assertEquals(new FlowEnd(RunEndState.STOPPED, List.of(statusCode404("createTickets_1"))), stop.end());
	}

	/** Only the look before the next request sees the end of the time. */
	@Test
	void endGivesRunTooLongAsTheReasonWhenTheLongestRunTimePreventedOnlyTheNextRequestOfANode() {
		Instant start = Instant.parse("2030-01-02T02:00:00Z");
		MovedClock clock = new MovedClock(start);
		stop.stopAfter(new LongestRunTime(clock, Duration.ofSeconds(60), Duration.ZERO));
		clock.moveTo(start.plusSeconds(59));
		boolean preventedBeforeTheEnd = stop.ofTheRequests().preventsTheNextRequest();
		clock.moveTo(start.plusSeconds(60));
		boolean preventedAtTheEnd = stop.ofTheRequests().preventsTheNextRequest();
		stop.addAcceptedError(statusCode404("createTickets_1"));

		FlowEnd end = stop.end();

		assertFalse(preventedBeforeTheEnd, "the run has 1 second left");
		assertTrue(preventedAtTheEnd, "the time of the run is over");
		assertEquals(RunEndState.FAILED, end.state());
		assertEquals(List.of("run-too-long"), end.errors().stream().map(ReportedError::code).toList());
		assertEquals(List.of(statusCode404("createTickets_1")), end.acceptedErrors());
	}

	@Test
	void endGivesCompletedWithTheErrorWhenTheUserStopsTheRunAfterTheLastRequestOfANode() {
		boolean prevented = stop.ofTheRequests().preventsTheNextRequest();
		stop.stopByUser();
		stop.addAcceptedError(statusCode404("createTickets_1"));

		assertFalse(prevented, "nobody stopped the run at that time");
		assertFalse(stop.ofTheRequests().preventedARequest(), "a prevented request");
		assertEquals(new FlowEnd(RunEndState.COMPLETED, List.of(), List.of(statusCode404("createTickets_1"))),
				stop.end());
	}

	private static List<ReportedError> errorsOfNodes(int number) {
		return IntStream.range(0, number).mapToObj(i -> statusCode404("notify_" + i)).toList();
	}

}
