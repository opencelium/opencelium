package io.opencelium.execution.ocel;

/**
 * What 1 part of an expression gives to the part around it. A missing value is a kind of its own and not an error yet,
 * because the part around it can accept it.
 */
sealed interface PartValue {

	/**
	 * A value.
	 *
	 * @param value  the JSON value as {@link ValueAnswer.Value} describes it, which can be {@code null}
	 * @param secret {@code true} when the value comes from a value with the secret mark
	 */
	record Present(Object value, boolean secret) implements PartValue {

		/** Only the mark: the value can be a credential. */
		@Override
		public String toString() {
			return "Present[secret=" + secret + "]";
		}

	}

	/**
	 * No value.
	 *
	 * @param reason   why the run has no value
	 * @param position the index of the first character of the reference or of the placeholder
	 */
	record Missing(MissingReason reason, int position) implements PartValue {

	}

}
