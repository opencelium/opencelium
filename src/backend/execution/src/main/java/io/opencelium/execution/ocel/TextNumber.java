package io.opencelium.execution.ocel;

import java.math.BigDecimal;

sealed interface TextNumber {

	record Found(BigDecimal number) implements TextNumber {

		/** Without the digits: the number can be a credential, for example a PIN. */
		@Override
		public String toString() {
			return "Found[]";
		}

	}

	record NoNumber() implements TextNumber {

	}

	record ExponentTooLarge() implements TextNumber {

	}

	record TooManyDigits() implements TextNumber {

	}

}
