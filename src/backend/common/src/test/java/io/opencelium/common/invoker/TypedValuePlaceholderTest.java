package io.opencelium.common.invoker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The text of an integer, a number or a boolean can be 1 placeholder, which a workflow replaces with a value of the
 * type. The value is the text of the placeholder without the spaces, tabs and line breaks around it, as a string. A
 * text with other characters around the placeholder, or with more than 1 brace pair, is outside the type. The typed
 * value does not examine the item name: it leaves an incorrect name to the placeholder text, so that the check of a
 * file can name the error as an incorrect placeholder.
 */
class TypedValuePlaceholderTest {

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "INTEGER", "NUMBER", "BOOLEAN" })
	void valueIsTheTextOfThePlaceholderWhenTheTextIsOnePlaceholder(ValueType type) {
		assertEquals("{count}", new TypedValue(type, null, "{count}").value());
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "INTEGER", "NUMBER", "BOOLEAN" })
	void valueIsThePlaceholderWithoutTheSpacesAroundItWhenTheTextHasSpacesAroundThePlaceholder(ValueType type) {
		assertEquals("{count}", new TypedValue(type, null, " \t\n{count}\r\n ").value());
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueFormat.class, names = { "INT32", "INT64" })
	void valueIsTheTextOfThePlaceholderWhenTheIntegerHasAFormatThatLimitsTheRange(ValueFormat format) {
		assertEquals("{count}", new TypedValue(ValueType.INTEGER, format, "{count}").value());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "12{count}", "{count}x", "{count}{count}", "{count", "count}", "\\{count}", "{a{b}}" })
	void constructorRefusesTheTextWhenTheTypeIsIntegerAndTheTextIsNotOnePlaceholder(String text) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(ValueType.INTEGER, null, text));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "NUMBER", "BOOLEAN" })
	void constructorRefusesTheTextWhenAPlaceholderHasOtherCharactersAroundIt(ValueType type) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(type, null, "1{count}"));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(value = ValueType.class, names = { "OBJECT", "ARRAY" })
	void constructorRefusesTheTextWhenTheTypeIsAnObjectOrAnArrayAndTheTextIsOnePlaceholder(ValueType type) {
		assertThrows(IllegalArgumentException.class, () -> new TypedValue(type, null, "{count}"));
	}

	/** The item name is no concern of the typed value, so an incorrect name is still the text of 1 placeholder. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{#token}", "{}", "{api key}" })
	void valueIsTheTextWhenTheTextIsOnePlaceholderWithAnIncorrectItemName(String text) {
		assertEquals(text, new TypedValue(ValueType.INTEGER, null, text).value());
	}

	@Test
	void valueKeepsTheSpacesAroundThePlaceholderWhenTheTypeIsString() {
		assertEquals(" {count} ", new TypedValue(ValueType.STRING, null, " {count} ").value());
	}

}
