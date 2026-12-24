package io.opencelium.execution.ocel;

import java.util.Optional;

/**
 * The result of 1 calculation: a value or an error. A value of a run can be a credential, so no kind shows a value in its
 * text form.
 *
 * @param <T> the type of the value
 */
public sealed interface CalculationResult<T> {

	/**
	 * A value.
	 *
	 * @param value  the value, which can be {@code null} for the JSON value {@code null}
	 * @param secret {@code true} when the value comes from a value with the secret mark, so that no log shows it
	 */
	record Calculated<T>(T value, boolean secret) implements CalculationResult<T> {

		/** Only the mark: a log line shows a record. */
		@Override
		public String toString() {
			return "Calculated[secret=" + secret + "]";
		}

	}

	/**
	 * An error.
	 *
	 * @param error    the kind of the error
	 * @param position the index of the first character of the part with the error: a reference, a placeholder, an
	 *                 operator, a function or a list; 0 for an error of the full expression. A character is 1 UTF-16 unit.
	 * @param reason   why the run has no value; empty for each other error than {@link CalculationError#MISSING_VALUE}
	 * @param message  1 full sentence with the cause; it shows no value of the run and no quoted text of the expression
	 */
	record Failed<T>(CalculationError error, int position, Optional<MissingReason> reason,
			String message) implements CalculationResult<T> {

	}

}
