package io.opencelium.execution.testsupport.assertion;

import java.math.BigDecimal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.opencelium.execution.ocel.ValueAnswer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

	/** Asserts that the answer is a value without the secret mark, whose compact JSON text is the literal. */
	public static void assertValue(String expectedJson, ValueAnswer answer) {
		ValueAnswer.Value value = assertInstanceOf(ValueAnswer.Value.class, answer);
		assertEquals(expectedJson, jsonOf(value.value()));
		assertFalse(value.secret(), "the secret mark");
	}

	/** Asserts that the answer is a value with the secret mark, whose compact JSON text is the literal. */
	public static void assertSecretValue(String expectedJson, ValueAnswer answer) {
		ValueAnswer.Value value = assertInstanceOf(ValueAnswer.Value.class, answer);
		assertEquals(expectedJson, jsonOf(value.value()));
		assertTrue(value.secret(), "the secret mark");
	}

	/** Asserts that the value is a number with the same digits as the literal, also a zero at its end. */
	public static void assertSameDigits(String expected, Object value) {
		assertEquals(new BigDecimal(expected), new BigDecimal(assertInstanceOf(Number.class, value).toString()));
	}

}
