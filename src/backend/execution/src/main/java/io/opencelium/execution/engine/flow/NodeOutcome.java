package io.opencelium.execution.engine.flow;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;

public sealed interface NodeOutcome {

	record Done(@Nullable Integer statusCode, int repeats, @Nullable RequestCounts requests) implements NodeOutcome {

		public Done(@Nullable Integer statusCode, int repeats) {
			this(statusCode, repeats, null);
		}

		public Done(@Nullable Integer statusCode) {
			this(statusCode, 0);
		}

	}

	record Failed(@Nullable Integer statusCode, List<ReportedError> errors, int repeats,
			@Nullable RequestCounts requests) implements NodeOutcome {

		public Failed {
			errors = List.copyOf(errors);
		}

		public Failed(@Nullable Integer statusCode, List<ReportedError> errors, int repeats) {
			this(statusCode, errors, repeats, null);
		}

		public Failed(@Nullable Integer statusCode, List<ReportedError> errors) {
			this(statusCode, errors, 0);
		}

	}

	record FailedAndContinues(@Nullable Integer statusCode, List<ReportedError> errors, int repeats,
			@Nullable RequestCounts requests) implements NodeOutcome {

		public FailedAndContinues {
			errors = List.copyOf(errors);
		}

		public FailedAndContinues(@Nullable Integer statusCode, ReportedError error, int repeats) {
			this(statusCode, List.of(error), repeats, null);
		}

		public FailedAndContinues(@Nullable Integer statusCode, ReportedError error) {
			this(statusCode, error, 0);
		}

	}

	record Stopped(@Nullable Integer statusCode, int repeats, @Nullable RequestCounts requests) implements NodeOutcome {

		public Stopped(@Nullable Integer statusCode, int repeats) {
			this(statusCode, repeats, null);
		}

		public Stopped(@Nullable Integer statusCode) {
			this(statusCode, 0);
		}

	}

}
