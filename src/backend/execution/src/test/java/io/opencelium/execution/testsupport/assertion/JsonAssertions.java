package io.opencelium.execution.testsupport.assertion;

import java.math.BigDecimal;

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
		assertEquals(new BigDecimal(expected), new BigDecimal(assertInstanceOf(Number.class, value).toString()));
	}

}
