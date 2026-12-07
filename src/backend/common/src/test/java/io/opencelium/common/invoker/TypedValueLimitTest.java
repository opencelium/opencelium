package io.opencelium.common.invoker;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The limits of the text of a typed value that the type itself does not give. The exact value of a number grows in time
 * with the square of its digits, and an invoker file can hold a default value of megabytes, so a text of an integer or
 * a number has at most {@value TypedValue#MAX_NUMBER_LENGTH} characters. The number written out in full has at most as
 * many, because a short text such as {@code 1e2147483647} stands for a number of gigabytes. An object and an array have
 * no text form. The spaces, tabs and line breaks around an integer, a number and a boolean do not count; a string keeps
 * its text. The text of a typed value shows no content.
 */
class TypedValueLimitTest {

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "INTEGER", "NUMBER" })
	void valueIsTheExactDecimalWhenTheTextHasTheLargestNumberOfCharacters(ValueType type) {
		String text = "7".repeat(TypedValue.MAX_NUMBER_LENGTH);

		assertEquals(new BigDecimal(text), new TypedValue(type, null, text).value());
	}

	/** The spaces and the line breaks around the text do not count, so they do not use the characters of the limit. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "INTEGER", "NUMBER" })
	void valueIsTheExactDecimalWhenTheLargestTextHasSpacesAndLineBreaksAroundIt(ValueType type) {
		String digits = "7".repeat(TypedValue.MAX_NUMBER_LENGTH);
		String text = " \n\t" + " ".repeat(500) + digits + "\r\n" + " ".repeat(500);

		assertEquals(new BigDecimal(digits), new TypedValue(type, null, text).value());
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "INTEGER", "NUMBER" })
	void constructorRefusesTheTextWhenItHasOneCharacterMoreThanTheLargestNumber(ValueType type) {
		String text = "7".repeat(TypedValue.MAX_NUMBER_LENGTH + 1);

		assertThrows(IllegalArgumentException.class, () -> new TypedValue(type, null, text));
	}

	@Test
	void toStringShowsNoPartOfTheTextWhenTheValueHasOne() {
		String text = "ocMarker" + UUID.randomUUID().toString().replace("-", "");

		assertFalse(new TypedValue(ValueType.STRING, null, text).toString().contains(text));
	}

	@Test
	void valueIsTheTextWhenTheStringHasMoreCharactersThanTheLargestNumber() {
		String text = "7".repeat(TypedValue.MAX_NUMBER_LENGTH + 1);

		assertEquals(text, new TypedValue(ValueType.STRING, null, text).value());
	}

	/** The number written out in full has 1000 digits at most; the zeros of a small number count too. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1e999", "-1e998", "1e-998", "0.000e0", "0e999999", "5E+900" })
	void valueIsTheExactDecimalWhenTheNumberWrittenOutInFullHasAtMostTheLargestNumberOfCharacters(String text) {
		assertSameDecimal(text, new TypedValue(ValueType.NUMBER, null, text).value());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1e1001", "-1e1000", "1e-1001", "1e2147483647", "1e-2147483647", "9.9E+2147483646" })
	void constructorRefusesTheTextWhenTheNumberWrittenOutInFullHasMoreThanTheLargestNumberOfCharacters(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.NUMBER, null, text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { " 50", "50 ", "\n50\n", "\t 50 \r\n" })
	void valueIsTheDecimalWithoutTheSpacesAroundItWhenTheTypeIsIntegerOrNumber(String text) {
		assertSameDecimal("50", new TypedValue(ValueType.INTEGER, null, text).value());
		assertSameDecimal("50", new TypedValue(ValueType.NUMBER, null, text).value());
	}

	@Test
	void valueIsTheBooleanWithoutTheSpacesAroundItWhenTheTypeIsBoolean() {
		assertEquals(Boolean.TRUE, new TypedValue(ValueType.BOOLEAN, null, "\n true \n").value());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "5 0", "\u00a050", " ", "\n" })
	void constructorRefusesTheTextWhenTheSpacesAreInsideItOrAreNoSpacesOfXml(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.INTEGER, null, text));
	}

	@Test
	void valueKeepsTheSpacesAroundTheTextWhenTheTypeIsString() {
		assertEquals("\n soon \n", new TypedValue(ValueType.STRING, null, "\n soon \n").value());
	}

	/** The exponent is beyond what a decimal holds. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1e99999999999", "1E-99999999999" })
	void constructorRefusesTheTextWhenTheNumberHasAnExponentThatADecimalCannotHold(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.NUMBER, null, text));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "OBJECT", "ARRAY" })
	void constructorRefusesTheTextWhenTheTypeIsAnObjectOrAnArray(ValueType type) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(type, null, "{}"));
	}

	/** A digit of another script gives a number to the decimal of the JDK, and JSON has no such number. */
	@Test
	void constructorRefusesTheTextWhenTheDigitsAreNotAscii() {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.INTEGER, null, "٣"));
	}

	/** Equal by value with each digit, and not by the scale only, so a lost digit fails. */
	private static void assertSameDecimal(String expected, Object value) {
		BigDecimal decimal = assertInstanceOf(BigDecimal.class, value, "the JSON value of " + expected);
		assertEquals(0, new BigDecimal(expected).compareTo(decimal),
				"the value " + decimal + " of the text " + expected);
	}

}
