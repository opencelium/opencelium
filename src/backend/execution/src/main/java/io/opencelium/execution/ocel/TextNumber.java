package io.opencelium.execution.ocel;

import java.math.BigDecimal;

/** What the read of a number in a text of a run gives. */
sealed interface TextNumber {

	/**
	 * The full text is a number.
	 *
	 * @param number the exact number
	 */
	record Found(BigDecimal number) implements TextNumber {

		/** Without the digits: the number can be a credential, for example a PIN. */
		@Override
		public String toString() {
			return "Found[]";
		}

	}

	/** The text does not have the JSON form of a number. */
	record NoNumber() implements TextNumber {

	}

	/** The text has the JSON form of a number, but no {@link BigDecimal} can have its exponent. */
	record ExponentTooLarge() implements TextNumber {

	}

	/** The text has the JSON form of a number, but it has more digits than a calculation reads. */
	record TooManyDigits() implements TextNumber {

	}

}
