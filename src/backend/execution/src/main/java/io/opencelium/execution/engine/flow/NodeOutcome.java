package io.opencelium.execution.engine.flow;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.ReportedError;

public sealed interface NodeOutcome {

	record Done(@Nullable Integer statusCode, int repeats) implements NodeOutcome {

		public Done(@Nullable Integer statusCode) {
			this(statusCode, 0);
		}

	}

	record Failed(@Nullable Integer statusCode, List<ReportedError> errors, int repeats) implements NodeOutcome {

		public Failed {
			errors = List.copyOf(errors);
		}

		public Failed(@Nullable Integer statusCode, List<ReportedError> errors) {
			this(statusCode, errors, 0);
		}

	}

	record FailedAndContinues(@Nullable Integer statusCode, ReportedError error, int repeats) implements NodeOutcome {

		public FailedAndContinues(@Nullable Integer statusCode, ReportedError error) {
			this(statusCode, error, 0);
		}

	}

	record Stopped(@Nullable Integer statusCode, int repeats) implements NodeOutcome {

		public Stopped(@Nullable Integer statusCode) {
			this(statusCode, 0);
		}

	}

}
