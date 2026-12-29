package io.opencelium.execution.request;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.TypedValue;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;

final class DefaultValue {

	private static final Set<ValueType> SIMPLE_TYPES = Set.of(ValueType.INTEGER, ValueType.NUMBER, ValueType.BOOLEAN);

	private DefaultValue() {
	}

	static Optional<String> text(Object value, UnaryOperator<String> fill) {
		if (value instanceof String text) {
			return Optional.of(fill.apply(text));
		}
		if (value instanceof BigDecimal number) {
			// The plain text can be much longer than the number in the invoker, so the fill must count it too.
			return Optional.of(fill.apply(number.toPlainString()));
		}
		if (value instanceof Boolean flag) {
			return Optional.of(flag.toString());
		}
		return Optional.empty();
	}

	static Optional<Object> typed(Field field, UnaryOperator<String> fill) {
		Object value = field.value();
		if (value instanceof BigDecimal || value instanceof Boolean) {
			return Optional.of(value);
		}
		if (value instanceof String text) {
			return Optional.of(typedText(field, fill.apply(text)));
		}
		return Optional.empty();
	}

	private static Object typedText(Field field, String replaced) {
		Optional<ValueType> type = ValueType.of(field.type()).filter(SIMPLE_TYPES::contains);
		if (type.isEmpty()) {
			return replaced;
		}
		try {
			Object value = new TypedValue(type.get(), ValueFormat.of(field.format()).orElse(null), replaced).value();
			return value instanceof String ? replaced : value;
		}
		catch (IllegalArgumentException outsideItsType) {
			return replaced;
		}
	}

}
