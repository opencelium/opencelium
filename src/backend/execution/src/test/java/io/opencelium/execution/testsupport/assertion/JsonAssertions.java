package io.opencelium.execution.testsupport.assertion;

import java.math.BigDecimal;
import java.math.MathContext;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * Compares a JSON value of a run with a literal. The Java type of a number is free, so a number is compared by its
 * digits.
 */
public final class JsonAssertions {

	private static final JsonMapper JSON = new JsonMapper();

	/** The digits that the calculating functions of a path keep. */
	private static final MathContext DIGITS_OF_A_FUNCTION = new MathContext(15);

	private JsonAssertions() {
	}

	/** @return the compact JSON text of the value; a text has its quotes, so it is never the same as a number */
	public static String jsonOf(Object value) {
		try {
			return JSON.writeValueAsString(value);
		}
		catch (JsonProcessingException notJson) {
			throw new AssertionError("The value is no JSON value.", notJson);
		}
	}

	/** Asserts that the value is a number with the same digits as the literal, also a zero at its end. */
	public static void assertSameDigits(String expected, Object value) {
		assertEquals(new BigDecimal(expected), digitsOf(value));
	}

	/** Asserts that the value is a number, and that its first 15 digits are the digits of the literal. */
	public static void assertSameFirst15Digits(String expected, Object value) {
		assertEquals(new BigDecimal(expected).stripTrailingZeros(),
				digitsOf(value).round(DIGITS_OF_A_FUNCTION).stripTrailingZeros());
	}

	private static BigDecimal digitsOf(Object value) {
		return new BigDecimal(assertInstanceOf(Number.class, value).toString());
	}

}
