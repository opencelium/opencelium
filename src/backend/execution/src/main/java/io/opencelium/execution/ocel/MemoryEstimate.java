package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/** Measured in a JVM with a heap of less than 32 GB: the references of a larger heap have 8 bytes and not 4. */
final class MemoryEstimate {

	private static final long TEXT = 40;

	/** Many texts need only 1 byte for a character, but the estimate would have to read each one to know that. */
	private static final long CHARACTER = 2;

	private static final long LIST = 24;

	private static final long SPACE_OF_A_FILLED_LIST = 56;

	private static final long ELEMENT = 5;

	private static final long OBJECT = 80;

	private static final long FIELD = 52;

	private static final long SMALL_NUMBER = 24;

	private static final long DECIMAL = 40;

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
