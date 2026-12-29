package io.opencelium.execution.data;

public sealed interface RequestPart {

	record None() implements RequestPart {

	}

	record Content(Object value) implements RequestPart {

		/** Without the value, which can be a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Content[]";
		}

	}

	/** In place of a content with a secret global variable, so that the run cannot keep the plaintext. */
	record Secret() implements RequestPart {

	}

}
