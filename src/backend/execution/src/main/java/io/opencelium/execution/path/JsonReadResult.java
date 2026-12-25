package io.opencelium.execution.path;

/** What the read of a JSON text by the rules of a response body gives. */
public sealed interface JsonReadResult {

	/**
	 * The full text is 1 JSON value.
	 *
	 * @param value the value, as {@link PathValue.Found} describes it, in new objects and arrays
	 */
	record Value(Object value) implements JsonReadResult {

		/** No value: it can be a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "Value[]";
		}

	}

	/** The text is no JSON value, or it has more than 1, or the JVM cannot keep the exponent of a number. */
	record NoJson() implements JsonReadResult {

	}

	/** The value has more than {@value ResponseDocuments#MAX_JSON_DEPTH} levels. */
	record TooManyLevels() implements JsonReadResult {

	}

	/** A number of the value has more than 1,000 digits. */
	record TooManyDigits() implements JsonReadResult {

	}

}
