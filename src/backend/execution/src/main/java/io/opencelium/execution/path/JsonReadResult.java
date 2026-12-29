package io.opencelium.execution.path;

public sealed interface JsonReadResult {

	record Value(Object value) implements JsonReadResult {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Value[]";
		}

	}

	record NoJson() implements JsonReadResult {

	}

	record TooManyLevels() implements JsonReadResult {

	}

	record TooManyDigits() implements JsonReadResult {

	}

}
