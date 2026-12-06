package io.opencelium.common.invoker;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A typed value has the JSON type of its type. An integer and a number are decimals with their exact value, also with
 * more digits than a {@code long} or a {@code double} holds. A boolean is {@code true} or {@code false}, in lower
 * case. A text, and a value without a type, stays the text of the file. The format {@code int32} or {@code int64}
 * limits an integer to the range of its size; the other formats do not limit a value. The constructor refuses a text
 * outside its type or its format with an {@link IllegalArgumentException}, and the message of the refusal holds no
 * part of the text.
 */
class TypedValueTest {

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0", "3", "-42", "123456789012345678901234567890" })
	void valueIsTheExactDecimalWhenTheTypeIsInteger(String text) {
		assertExactDecimal(text, new TypedValue(ValueType.INTEGER, null, text).value());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0.5", "-2.25", "7", "0.1000000000000000055511151231257827021181583404541015625",
			"12345678901234567890.5" })
	void valueIsTheExactDecimalWhenTheTypeIsNumber(String text) {
		assertExactDecimal(text, new TypedValue(ValueType.NUMBER, null, text).value());
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "INT32, 2147483647", "INT32, -2147483648", "INT64, 9223372036854775807",
			"INT64, -9223372036854775808" })
	void valueIsTheExactDecimalWhenTheIntegerIsAtALimitOfItsFormat(ValueFormat format, String text) {
		assertExactDecimal(text, new TypedValue(ValueType.INTEGER, format, text).value());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "true", "false" })
	void valueIsTheBooleanWhenTheTypeIsBoolean(String text) {
		assertEquals(Boolean.valueOf(text), new TypedValue(ValueType.BOOLEAN, null, text).value());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "007", "", "Example Desk", "{apiKey}" })
	void valueIsTheTextOfTheFileWhenTheTypeIsString(String text) {
		assertEquals(text, new TypedValue(ValueType.STRING, null, text).value());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "007", "", "true", "3" })
	void valueIsTheTextOfTheFileWhenTheValueHasNoType(String text) {
		assertEquals(text, new TypedValue(null, null, text).value());
	}

	/** Only int32 and int64 limit a value: a text that is no date keeps its format date. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueFormat.class, names = { "DATE", "DATE_TIME", "UUID", "EMAIL", "BYTE" })
	void valueIsTheTextOfTheFileWhenTheStringHasAFormatThatDoesNotLimitIt(ValueFormat format) {
		assertEquals("soon", new TypedValue(ValueType.STRING, format, "soon").value());
	}

	/** The formats float and double do not limit a number: it keeps each digit. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueFormat.class, names = { "FLOAT", "DOUBLE" })
	void valueIsTheExactDecimalWhenTheNumberHasTheFormatFloatOrDouble(ValueFormat format) {
		String text = "0.1000000000000000055511151231257827021181583404541015625";

		assertExactDecimal(text, new TypedValue(ValueType.NUMBER, format, text).value());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "abc", "3.5", "1,000", "0x1F" })
	void constructorRefusesTheTextWhenTheTypeIsIntegerAndTheTextIsNoWholeNumber(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.INTEGER, null, text));
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "INT32, 2147483648", "INT32, -2147483649", "INT64, 9223372036854775808",
			"INT64, -9223372036854775809" })
	void constructorRefusesTheIntegerWhenItIsOutsideTheRangeOfItsFormat(ValueFormat format, String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.INTEGER, format, text));
	}

	/** JSON has no value for "not a number" and for an infinite number. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "abc", "1,5", "NaN", "Infinity", "0x1F" })
	void constructorRefusesTheTextWhenTheTypeIsNumberAndTheTextIsNoNumber(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.NUMBER, null, text));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "yes", "TRUE", "on" })
	void constructorRefusesTheTextWhenTheTypeIsBooleanAndTheTextIsNotTrueOrFalse(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.BOOLEAN, null, text));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "INTEGER", "NUMBER", "BOOLEAN" })
	void constructorRefusesTheTextWithoutAPartOfItInTheMessageWhenTheTextIsOutsideItsType(ValueType type) {
		String text = "ocMarker" + UUID.randomUUID().toString().replace("-", "");

		String message = assertThrows(IllegalArgumentException.class, () -> new TypedValue(type, null, text))
			.getMessage();

		assertFalse(message != null && message.contains(text), "The message of the refusal holds the text.");
	}

	/** The text is no part of the smallest int64, -9223372036854775808, which a message could name. */
	@Test
	void constructorRefusesTheTextWithoutAPartOfItInTheMessageWhenTheIntegerIsOutsideItsFormat() {
		String text = "9223372036854775809";

		String message = assertThrows(IllegalArgumentException.class,
				() -> new TypedValue(ValueType.INTEGER, ValueFormat.INT64, text))
			.getMessage();

		assertFalse(message != null && message.contains(text), "The message of the refusal holds the text.");
	}

	/** Equal by value with each digit, and not equal by the scale only, so a lost digit fails. */
	private static void assertExactDecimal(String text, Object value) {
		BigDecimal decimal = assertInstanceOf(BigDecimal.class, value, "the JSON value of " + text);
		assertEquals(0, new BigDecimal(text).compareTo(decimal), "the value " + decimal + " of the text " + text);
	}

}
