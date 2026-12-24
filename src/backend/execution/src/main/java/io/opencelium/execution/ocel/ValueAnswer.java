package io.opencelium.execution.ocel;

import io.opencelium.execution.path.ExceededLimit;

/**
 * The answer to a {@link ValueQuestion}. A value of a run can be a credential, so no kind shows a value in its text form.
 */
public sealed interface ValueAnswer {

	/**
	 * A value, which can also be the JSON value {@code null}. It keeps its JSON type, and a number keeps each digit.
	 *
	 * @param value  the JSON value: a {@link java.util.Map} for an object, a {@link java.util.List} for an array, a
	 *               {@link String}, a {@link Number}, a {@link Boolean}, or {@code null} for a JSON {@code null}
	 * @param secret {@code true} when the value comes from a secret global variable, so that no log shows it
	 */
	record Value(Object value, boolean secret) implements ValueAnswer {

		/** Only the mark: a log line shows a record. */
		@Override
		public String toString() {
			return "Value[secret=" + secret + "]";
		}

	}

	/**
	 * No value.
	 *
	 * @param reason why the run has no value for the question
	 */
	record Missing(MissingReason reason) implements ValueAnswer {

	}

	/** An error: the reference reads a part of a request that got the value of a secret global variable. */
	record SecretInRequest() implements ValueAnswer {

	}

	/**
	 * An error: the evaluation of the path goes above a limit. It is not a missing value, so nothing that permits a
	 * missing value hides it.
	 *
	 * @param limit the limit
	 */
	record AboveLimit(ExceededLimit limit) implements ValueAnswer {

	}

}
