package io.opencelium.execution.path;

public sealed interface PathValue {

	/** {@code value} is {@code null} for the JSON value {@code null}. */
	record Found(Object value) implements PathValue {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Found[]";
		}

	}

	record JsonText(String text) implements PathValue {

		/** Only the length: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "JsonText[length=" + text.length() + "]";
		}

	}

	record NoPlace() implements PathValue {

	}

	record NoResult() implements PathValue {

	}

	record NotReadable() implements PathValue {

	}

	record AboveLimit(ExceededLimit limit) implements PathValue {

	}

}
