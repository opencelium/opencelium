package io.opencelium.common.invoker;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

public record TypedValue(ValueType type, ValueFormat format, String text) {

	/** A file can have a text of megabytes, and the exact value of a very long number needs much time. */
	static final int MAX_NUMBER_LENGTH = 1000;

	private static final Pattern WHOLE_NUMBER = Pattern.compile("[+-]?[0-9]+");

	private static final Pattern NUMBER = Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)([eE][+-]?[0-9]+)?");

	private static final BigDecimal INT32_MIN = BigDecimal.valueOf(Integer.MIN_VALUE);

	private static final BigDecimal INT32_MAX = BigDecimal.valueOf(Integer.MAX_VALUE);

	private static final BigDecimal INT64_MIN = BigDecimal.valueOf(Long.MIN_VALUE);

	private static final BigDecimal INT64_MAX = BigDecimal.valueOf(Long.MAX_VALUE);

	public TypedValue {
		Objects.requireNonNull(text, "text");
		valueOf(type, format, text);
	}

	public Object value() {
		return valueOf(type, format, text);
	}

	private static Object valueOf(ValueType type, ValueFormat format, String text) {
		if (type == null) {
			return text;
		}
		if (type == ValueType.INTEGER || type == ValueType.NUMBER || type == ValueType.BOOLEAN) {
			String withoutSpaces = withoutSpacesAround(text);
			if (PlaceholderText.isOnePlaceholderForm(withoutSpaces)) {
				return withoutSpaces;
			}
		}
		return switch (type) {
			case STRING -> text;
			case INTEGER -> integer(format, text);
			case NUMBER -> decimal(NUMBER, text);
			case BOOLEAN -> bool(text);
			case OBJECT, ARRAY -> throw outsideItsType();
		};
	}

	@Override
	public String toString() {
		return "TypedValue[type=" + type + ", format=" + format + ", text=" + ModelSupport.masked(text) + "]";
	}

	private static BigDecimal integer(ValueFormat format, String text) {
		BigDecimal integer = decimal(WHOLE_NUMBER, text);
		boolean outsideItsFormat = format == ValueFormat.INT32 && isOutside(integer, INT32_MIN, INT32_MAX)
				|| format == ValueFormat.INT64 && isOutside(integer, INT64_MIN, INT64_MAX);
		if (outsideItsFormat) {
			throw outsideItsType();
		}
		return integer;
	}

	private static boolean isOutside(BigDecimal value, BigDecimal lowest, BigDecimal highest) {
		return value.compareTo(lowest) < 0 || value.compareTo(highest) > 0;
	}

	private static BigDecimal decimal(Pattern form, String text) {
		String number = withoutSpacesAround(text);
		if (number.length() > MAX_NUMBER_LENGTH || !form.matcher(number).matches()) {
			throw outsideItsType();
		}
		try {
			BigDecimal decimal = new BigDecimal(number);
			if (plainLength(decimal) > MAX_NUMBER_LENGTH) {
				throw outsideItsType();
			}
			return decimal;
		}
		catch (NumberFormatException ex) {
			throw outsideItsType();
		}
	}

	/**
	 * Calculated, because {@link BigDecimal#toPlainString()} needs gigabytes for a short text such as
	 * {@code 1e2147483647}.
	 */
	private static long plainLength(BigDecimal number) {
		long scale = number.scale();
		long digits = number.precision();
		long length;
		if (number.signum() == 0) {
			length = scale > 0 ? scale + 2 : 1;
		}
		else if (scale <= 0) {
			length = digits - scale;
		}
		else {
			length = digits > scale ? digits + 1 : scale + 2;
		}
		return number.signum() < 0 ? length + 1 : length;
	}

	private static Boolean bool(String text) {
		return switch (withoutSpacesAround(text)) {
			case "true" -> Boolean.TRUE;
			case "false" -> Boolean.FALSE;
			default -> throw outsideItsType();
		};
	}

	private static String withoutSpacesAround(String text) {
		int start = 0;
		int end = text.length();
		while (start < end && isSpace(text.charAt(start))) {
			start++;
		}
		while (end > start && isSpace(text.charAt(end - 1))) {
			end--;
		}
		return text.substring(start, end);
	}

	private static boolean isSpace(char character) {
		return character == ' ' || character == '\t' || character == '\n' || character == '\r';
	}

	/** Without the text, because a default value can hold a credential. */
	private static IllegalArgumentException outsideItsType() {
		return new IllegalArgumentException("The text is outside its type, its format or its limits.");
	}

}
