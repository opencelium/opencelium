package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;

public record FlowEnd(RunEndState state, List<ReportedError> errors, List<ReportedError> acceptedErrors) {

	public FlowEnd {
		errors = List.copyOf(errors);
		acceptedErrors = List.copyOf(acceptedErrors);
	}

	public FlowEnd(RunEndState state, List<ReportedError> errors) {
		this(state, errors, List.of());
	}

	/** The limit cuts the accepted errors first, so that the most errors of a run never hide its reason. */
	public static FlowEnd limited(RunEndState state, List<ReportedError> errors, List<ReportedError> acceptedErrors) {
		List<ReportedError> reasons = errors.stream().limit(RunEndReport.MAX_ERRORS).toList();
		return new FlowEnd(state, reasons,
				acceptedErrors.stream().limit(RunEndReport.MAX_ERRORS - reasons.size()).toList());
	}

}
