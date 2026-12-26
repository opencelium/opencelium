package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;

/**
 * The end of the flow of 1 run.
 *
 * @param state  the end state of the run
 * @param errors the reasons of a failed run, or the errors of a stopped run after its stop, in the order in which the flow
 *               got them; empty for a completed run
 */
public record FlowEnd(RunEndState state, List<ReportedError> errors) {

	/** Copies the list, so that the end does not change after its constructor. */
	public FlowEnd {
		errors = List.copyOf(errors);
	}

}
