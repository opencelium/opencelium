package io.opencelium.execution.ocel;

import java.util.Optional;

public sealed interface CalculationResult<T> {

	record Calculated<T>(T value, boolean secret) implements CalculationResult<T> {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Calculated[secret=" + secret + "]";
		}

	}

	record Failed<T>(CalculationError error, int position, Optional<MissingReason> reason,
			String message) implements CalculationResult<T> {

	}

}
