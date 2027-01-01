package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;

/// `accepted` errors do not stop the run.
public record ErrorsOfANode(List<ReportedError> errors, boolean accepted) {

	public ErrorsOfANode {
		errors = List.copyOf(errors);
	}

}
