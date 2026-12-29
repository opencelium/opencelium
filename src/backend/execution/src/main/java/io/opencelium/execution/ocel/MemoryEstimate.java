package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * Estimates the memory of 1 JSON value in this JVM, in bytes. The estimate comes only from the form of the value, so
 * equal forms always give the same number.
 * <p>
 * The fixed parts come from a measurement of the values that a run reads from a JSON text, in a JVM with a heap of less
 * than 32 GB. A larger heap needs more memory for each value, because its references have 8 bytes and not 4.
 */
final class MemoryEstimate {

	/** The object of a text, and the object with its characters. */
	private static final long TEXT = 40;

	/**
	 * The JVM keeps a text with only characters of ISO 8859-1 in 1 byte for each character. To know that, the estimate
	 * would read each character, so it uses the 2 bytes of the other texts.
	 */
	private static final long CHARACTER = 2;

	private static final long LIST = 24;

	/** The first element gives a list space for 10 elements. */
	private static final long SPACE_OF_A_FILLED_LIST = 56;

	/** The reference to an element, with a part of the free space at the end of the list. */
	private static final long ELEMENT = 5;

	/** The object, with its smallest table for the names. */
	private static final long OBJECT = 80;

	/** The entry of a field and its place in the table, without the name and the value. */
	private static final long FIELD = 52;

	/** A whole number with less than 64 bits. */
	private static final long SMALL_NUMBER = 24;

	/** A number with digits after the point, or with an exponent. */
	private static final long DECIMAL = 40;

	/** The object with the digits of a number, when they do not fit in 64 bits. */
	private static final long LARGE_NUMBER = 56;

	private MemoryEstimate() {
	}

	static long of(Object value) {
		return switch (value) {
			case String text -> ofText(text.length());
			case BigDecimal decimal -> DECIMAL + ofDigits(decimal.unscaledValue());
			case BigInteger integer -> SMALL_NUMBER + ofDigits(integer);
			case Number _ -> SMALL_NUMBER;
			case List<?> list -> ofList(list.size());
			case Map<?, ?> object -> OBJECT + FIELD * object.size();
			// The JVM has these values 1 time only.
			case Boolean _ -> 0;
			case null -> 0;
			default -> throw new IllegalStateException("The run gave an object that is no JSON value.");
		};
	}

	static long ofText(int characters) {
		return TEXT + ofCharacters(characters);
	}

	static long ofCharacters(int characters) {
		return CHARACTER * characters;
	}

	static long ofList(int elements) {
		return elements == 0 ? LIST : LIST + SPACE_OF_A_FILLED_LIST + ELEMENT * elements;
	}

	static long ofNextElement(int elements) {
		return ofList(elements + 1) - ofList(elements);
	}

	static long ofField(String name) {
		return FIELD + ofText(name.length());
	}

	static long ofPlaceInATable() {
		return FIELD;
	}

	private static long ofDigits(BigInteger digits) {
		int bits = digits.bitLength();
		return bits < Long.SIZE ? 0 : LARGE_NUMBER + bits / Byte.SIZE;
	}

}
