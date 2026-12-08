package io.opencelium.common.invoker;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A value of an invoker file with its type, for example the default value of a parameter or of a field. The value has
 * the JSON type of its type, and a number keeps its exact value, also beyond the range of a {@code long} and the
 * precision of a {@code double}. The constructor refuses a text outside its type, or an integer outside the range of
 * the format {@code int32} or {@code int64}, with an {@link IllegalArgumentException}; the message of the refusal
 * holds no part of the text, because a default value can hold a credential. The other formats do not limit a value.
 * <p>
 * The spaces, tabs and line breaks around the text of an integer, a number and a boolean do not count, and a string
 * keeps its text as it is. A text of an integer or a number has at most {@value #MAX_NUMBER_LENGTH} characters, and so
 * has its decimal written out in full: the exact value of a longer text costs time that grows with the square of its
 * length, a file can hold a text of megabytes, and an exponent such as {@code 1e2147483647} is a short text for a
 * number of gigabytes. An object and an array have no text form, so each text is outside their type.
 * <p>
 * The text of an integer, a number or a boolean can also be 1 placeholder, which a workflow replaces with a value of
 * the type. The value is then the text of the placeholder without the spaces around it, as a {@link String}. A text
 * with other characters around the placeholder is outside the type. The constructor does not examine the item name in
 * the braces: {@link PlaceholderText} does that, so the check of a file can name an incorrect placeholder as such.
 * <p>
 * The text of the record shows no content, because a default value can hold a credential.
 *
 * @param type   the type of the value; {@code null} when the file gives none, and then the value is a text
 * @param format the format of the type, for example {@link ValueFormat#INT64}; {@code null} when the file gives none
 * @param text   the text of the value in the file
 */
public record TypedValue(ValueType type, ValueFormat format, String text) {

	/** The largest number of characters in the text of an integer or a number, and in its decimal written out. */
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

	/**
	 * @return the value in its JSON type: a {@link java.math.BigDecimal} for an integer and for a number, a
	 *         {@link Boolean} for a boolean, and the {@link String} of the file for a text; the {@link String} of the
	 *         placeholder, without the spaces around it, for an integer, a number or a boolean that is 1 placeholder
	 */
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

	/**
	 * The text without the spaces around it has the form of the pattern in ASCII digits, at most
	 * {@value #MAX_NUMBER_LENGTH} characters, and a decimal that, written out in full, has at most as many. The
	 * decimal is never written out before the test.
	 */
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
	 * The number of characters that {@link BigDecimal#toPlainString()} would write, found from the precision and the
	 * scale, so that a number such as {@code 1e2147483647} costs no memory.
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

	/** The text without the spaces, tabs and line breaks at its start and its end. */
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

	/** The message names no part of the text. */
	private static IllegalArgumentException outsideItsType() {
		return new IllegalArgumentException("The text is outside its type, its format or its limits.");
	}

}
