package io.opencelium.execution.engine.flow;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;

import static io.opencelium.execution.testsupport.fixture.FlowFixture.statusCode404;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The end of a run that has an internal error after the start of its flow, but outside the walk, for example at the close
 * of the execution data. The first reason gives the end state here too, and no earlier error gets lost.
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

}
