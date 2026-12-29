package io.opencelium.execution.ocel;

import io.opencelium.execution.path.ExceededLimit;

public sealed interface ValueAnswer {

	/** {@code value} is a map, a list, a text, a number, a boolean or null: a calculation throws for another class. */
	record Value(Object value, boolean secret) implements ValueAnswer {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Value[secret=" + secret + "]";
		}

	}

	record Missing(MissingReason reason) implements ValueAnswer {

	}

	record SecretInRequest() implements ValueAnswer {

	}

	record AboveLimit(ExceededLimit limit) implements ValueAnswer {

	}

}
