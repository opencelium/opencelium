package io.opencelium.common.invoker;

/**
 * A value of an invoker file with its type, for example the default value of a parameter or of a field. The value has
 * the JSON type of its type, and a number keeps its exact value, also beyond the range of a {@code long} and the
 * precision of a {@code double}. The constructor refuses a text outside its type, or an integer outside the range of
 * the format {@code int32} or {@code int64}, with an {@link IllegalArgumentException}; the message of the refusal
 * holds no part of the text, because a default value can hold a credential. The other formats do not limit a value.
 *
 * @param type   the type of the value; {@code null} when the file gives none, and then the value is a text
 * @param format the format of the type, for example {@link ValueFormat#INT64}; {@code null} when the file gives none
 * @param text   the text of the value in the file
 */
public record TypedValue(ValueType type, ValueFormat format, String text) {

	/**
	 * @return the value in its JSON type: a {@link java.math.BigDecimal} for an integer and for a number, a
	 *         {@link Boolean} for a boolean, and the {@link String} of the file for a text
	 */
	public Object value() {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
