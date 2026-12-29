package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;

public sealed interface ConditionOutcome {

	record Calculated(boolean value) implements ConditionOutcome {

	}

	record Failed(List<ReportedError> errors) implements ConditionOutcome {

		public Failed {
			errors = List.copyOf(errors);
		}

		public Failed(ReportedError error) {
			this(List.of(error));
		}

	}

	record Stopped() implements ConditionOutcome {

	}

}
