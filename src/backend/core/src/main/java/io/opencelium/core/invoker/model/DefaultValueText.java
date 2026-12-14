package io.opencelium.core.invoker.model;

import java.math.BigDecimal;

/**
 * The text of a default value of the invoker model: of a parameter or of a field. The stored form and the invoker file
 * both keep a default value as this text, so that the 2 forms give the same value when they are read back.
 */
public final class DefaultValueText {

	private DefaultValueText() {
	}

	/**
	 * The decimal of an integer or a number, the flag of a boolean, and the text of the file for another value. A
	 * placeholder in place of a number or a flag is a text of the file too.
	 *
	 * @param value the default value in the JSON type of its type: a {@link BigDecimal}, a {@link Boolean} or a
	 *              {@link String}; {@code null} when the model has none
	 * @return the text that reads back as an equal value; {@code null} when the model has no value
	 */
	public static String of(Object value) {
		if (value instanceof BigDecimal decimal) {
			return decimalText(decimal);
		}
		return value instanceof Boolean ? value.toString() : (String) value;
	}

	/**
	 * The text of a decimal that reads back as an equal decimal: the same digits and the same scale, within the limit
	 * of 1,000 characters for the text of a number. A decimal with a negative scale, a number with a positive exponent
	 * in the file, is its digits, {@code E} and the negated scale. That text is never longer than the text in the file.
	 * The text form of {@link BigDecimal} would add a point and a sign to the exponent, so a long number would pass the
	 * limit, and the plain form would add zeros and lose the scale. A decimal with another scale has the text form of
	 * {@link BigDecimal}, which is never longer than its plain form, and the plain form of a decimal of a valid file is
	 * within the limit.
	 */
	private static String decimalText(BigDecimal decimal) {
		if (decimal.scale() < 0) {
			return decimal.unscaledValue() + "E" + -(long) decimal.scale();
		}
		return decimal.toString();
	}

}
