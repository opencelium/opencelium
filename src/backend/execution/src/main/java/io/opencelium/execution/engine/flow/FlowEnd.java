package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;

/**
 * The end of the flow of 1 run.
 *
 * @param state  the end state of the run
 * @param errors the reasons of a failed run, or the errors of a stopped run after its stop, in the order in which the flow
 *               got them. After them, for each end state, the errors of the nodes whose failure did not stop the run, in the
 *               order in which these nodes ended.
 */
public record FlowEnd(RunEndState state, List<ReportedError> errors) {

	/** Copies the list, so that the end does not change after its constructor. */
	public FlowEnd {
		errors = List.copyOf(errors);
	}

}
