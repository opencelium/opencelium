package io.opencelium.core.invoker.model;

import java.math.BigDecimal;

public final class DefaultValueText {

	private DefaultValueText() {
	}

	/** The database and the invoker file hold this text, so it must read back as an equal value. */
	public static String of(Object value) {
		if (value instanceof BigDecimal decimal) {
			return decimalText(decimal);
		}
		return value instanceof Boolean ? value.toString() : (String) value;
	}

	/**
	 * {@link BigDecimal#toString()} writes {@code 12E400} as {@code 1.2E+401}: 2 more characters can pass the limit of
	 * {@code TypedValue}. {@link BigDecimal#toPlainString()} loses the scale, and writes 1 GB for the number
	 * {@code 1E999999999} of a JSON body, which comes here before the check.
	 */
	private static String decimalText(BigDecimal decimal) {
		if (decimal.scale() < 0) {
			return decimal.unscaledValue() + "E" + -(long) decimal.scale();
		}
		return decimal.toString();
	}

}
