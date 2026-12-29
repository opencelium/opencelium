package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;

public record FlowEnd(RunEndState state, List<ReportedError> errors, List<ReportedError> acceptedErrors) {

	public FlowEnd {
		errors = List.copyOf(errors);
		acceptedErrors = List.copyOf(acceptedErrors);
	}

	public FlowEnd(RunEndState state, List<ReportedError> errors) {
		this(state, errors, List.of());
	}

}
