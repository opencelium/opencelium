package io.opencelium.execution.ocel;

sealed interface PartValue {

	record Present(Object value, boolean secret) implements PartValue {

		/** Comes before each look at the type or the content, so that the error does not depend on the secret. */
		Object valueWithoutSecret(ReadingPlace place) {
			if (secret) {
				throw FailedCalculationException.secretNotPermitted(place);
			}
			return value;
		}

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Present[secret=" + secret + "]";
		}

	}

	record Missing(MissingReason reason, int position) implements PartValue {

	}

}
