package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;

public sealed interface NodeOutcome {

	record Done(Integer statusCode) implements NodeOutcome {

	}

	record Failed(Integer statusCode, List<ReportedError> errors) implements NodeOutcome {

		public Failed {
			errors = List.copyOf(errors);
		}

	}

	record FailedAndContinues(Integer statusCode, ReportedError error) implements NodeOutcome {

	}

	record Stopped(Integer statusCode) implements NodeOutcome {

	}

}
