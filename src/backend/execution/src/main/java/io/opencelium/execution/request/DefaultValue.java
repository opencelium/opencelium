package io.opencelium.execution.request;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.TypedValue;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;

/**
 * The default value of a parameter or of a field of a request, with each placeholder replaced by the value of its item.
 * The model holds a default value as a decimal, a boolean or a text.
 */
final class DefaultValue {

	/** The types whose default value can be 1 placeholder, which gives a text. */
	private static final Set<ValueType> SIMPLE_TYPES = Set.of(ValueType.INTEGER, ValueType.NUMBER, ValueType.BOOLEAN);

	private DefaultValue() {
	}

	/**
	 * @param value     the default value; {@code null} when the model has none
	 * @param itemValue gives the text for the item name of a placeholder; it must not give {@code null}
	 * @return the value as text, a decimal in its plain form; empty for a value that has no text form
	 * @throws IllegalArgumentException when a text has an incorrect placeholder; the message holds no part of the text
	 */
	static Optional<String> text(Object value, Function<String, String> itemValue) {
		if (value instanceof String text) {
			return Optional.of(PlaceholderText.replacePlaceholders(text, itemValue));
		}
		if (value instanceof BigDecimal number) {
			return Optional.of(number.toPlainString());
		}
		if (value instanceof Boolean flag) {
			return Optional.of(flag.toString());
		}
		return Optional.empty();
	}

	/**
	 * @param field     a field with a scalar type
	 * @param itemValue gives the text for the item name of a placeholder; it must not give {@code null}
	 * @return the default value in its JSON type: a decimal, a boolean or a text. A value of an integer, a number or a
	 *         boolean that is 1 placeholder is the replaced text in that type when the text has the type, else the
	 *         text. Empty when the field has no default value.
	 * @throws IllegalArgumentException when a text has an incorrect placeholder; the message holds no part of the text
	 */
	static Optional<Object> typed(Field field, Function<String, String> itemValue) {
		Object value = field.value();
		if (value instanceof BigDecimal || value instanceof Boolean) {
			return Optional.of(value);
		}
		if (value instanceof String text) {
			return Optional.of(typedText(field, PlaceholderText.replacePlaceholders(text, itemValue)));
		}
		return Optional.empty();
	}

	/** The text in the type of the field when it has that type, else the text as it is. */
	private static Object typedText(Field field, String replaced) {
		Optional<ValueType> type = ValueType.of(field.type()).filter(SIMPLE_TYPES::contains);
		if (type.isEmpty()) {
			return replaced;
		}
		try {
			Object value = new TypedValue(type.get(), ValueFormat.of(field.format()).orElse(null), replaced).value();
			// A text that has the form of 1 placeholder stays a text.
			return value instanceof String ? replaced : value;
		}
		catch (IllegalArgumentException outsideItsType) {
			// The refusal names no part of the text, and the text is the value.
			return replaced;
		}
	}

}
