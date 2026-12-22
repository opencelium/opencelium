package io.opencelium.core.tenant.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.bson.types.Decimal128;

/**
 * Changes a JSON value into its stored form in a tenant document, and back. A JSON value is a {@link String}, a
 * {@link Number}, a {@link Boolean}, {@code null}, a {@link java.util.Map} for a JSON object or a
 * {@link java.util.List} for a JSON array, at each depth.
 * <p>
 * The stored form has only types that the database keeps. The database and its client give some keys a meaning, so a
 * key that is empty, that is {@code _class}, or that starts with {@code $} or {@code %} gets 1 more {@code %} at its
 * start. The way back removes it, so each key and each value come back as they were.
 * <p>
 * An {@link Integer} and a {@link Long} stay as they are. Each other number becomes the decimal type of the database.
 * That type and the text form of the database change some values without a message, so a read would give another value
 * than the write got. The write refuses these values. {@link #keepsNumber} and {@link #keepsText} give the same rules to
 * a feature that examines a value before the write.
 * <p>
 * No exception of this class shows a part of the value in its text, because the value can be confidential and a log line
 * can hold the text.
 */
public final class StoredJson {

	/** The largest number of digits of a number that the database keeps. */
	public static final int MAX_DIGITS = 34;

	/** The key that the database client reads as the name of a Java class. */
	private static final String CLASS_KEY = "_class";

	/** The start of an operator and of a reference of the database. */
	private static final String OPERATOR_START = "$";

	/** The mark of a changed key. A key that starts with it gets a second one, so 2 keys never have 1 stored key. */
	private static final String MARK = "%";

	private StoredJson() {
	}

	/**
	 * Tells if the database keeps the number as it is, with each digit. A number with {@value #MAX_DIGITS} digits or less
	 * can also have an exponent that the database does not have. For some of these exponents the decimal type adds or
	 * removes zeros at the end, for example for {@code 1E+6144}, and this method refuses such a number too.
	 *
	 * @param number the number of a JSON value
	 * @return {@code true} when a read gives the same digits and the same exponent
	 */
	public static boolean keepsNumber(Number number) {
		return number instanceof Integer || number instanceof Long || toDecimal(number).isPresent();
	}

	/**
	 * Tells if the database keeps the text as it is. It keeps a text in UTF-8, which has no form for half of a surrogate
	 * pair, so it puts U+FFFD in place of each half. 2 keys of 1 object can then be the same key.
	 *
	 * @param text a text or a key of a JSON value
	 * @return {@code true} when the text has no half of a surrogate pair
	 */
	public static boolean keepsText(String text) {
		return text.codePoints().noneMatch(codePoint -> Character.getType(codePoint) == Character.SURROGATE);
	}

	/**
	 * @param value a JSON value that the database can keep; {@code null} for a JSON {@code null}
	 * @return the value for a field of a tenant document
	 * @throws IllegalArgumentException when a part of the value is no JSON value, is a number that {@link #keepsNumber}
	 *                                  refuses, or is a text or a key that {@link #keepsText} refuses
	 */
	public static Object toStored(Object value) {
		return switch (value) {
			case Map<?, ?> object -> {
				Document stored = new Document();
				object.forEach((key, each) -> stored.append(toStoredKey((String) key), toStored(each)));
				yield stored;
			}
			case List<?> list -> list.stream().map(StoredJson::toStored).toList();
			case Integer _, Long _ -> value;
			case Number number -> toDecimal(number).orElseThrow(() -> new IllegalArgumentException(
					"The database cannot keep a number of the value as it is."));
			case String text -> requireKept(text);
			case Boolean _ -> value;
			case null -> null;
			default -> throw new IllegalArgumentException(
					"An object of the class " + value.getClass().getName() + " is no JSON value.");
		};
	}

	/**
	 * @param stored the value of a field of a tenant document, in the form of {@link #toStored}
	 * @return the JSON value; {@code null} for a JSON {@code null}
	 * @throws IllegalStateException when a part of the value has a type that no JSON value has in the stored form
	 */
	public static Object fromStored(Object stored) {
		return switch (stored) {
			case Map<?, ?> object -> {
				Map<String, Object> value = new LinkedHashMap<>();
				object.forEach((key, each) -> value.put(fromStoredKey((String) key), fromStored(each)));
				yield value;
			}
			case List<?> list -> list.stream().map(StoredJson::fromStored).toList();
			case Decimal128 decimal -> decimal.bigDecimalValue();
			case String _, Number _, Boolean _ -> stored;
			case null -> null;
			default -> throw new IllegalStateException(
					"A stored value of the class " + stored.getClass().getName() + " is no JSON value.");
		};
	}

	private static String toStoredKey(String key) {
		requireKept(key);
		boolean reserved = key.isEmpty() || key.equals(CLASS_KEY) || key.startsWith(OPERATOR_START)
				|| key.startsWith(MARK);
		return reserved ? MARK + key : key;
	}

	private static String fromStoredKey(String storedKey) {
		return storedKey.startsWith(MARK) ? storedKey.substring(MARK.length()) : storedKey;
	}

	private static String requireKept(String text) {
		if (!keepsText(text)) {
			throw new IllegalArgumentException("The database cannot keep a text or a key of the value as it is.");
		}
		return text;
	}

	/**
	 * The conversion refuses only some of the numbers that the decimal type does not have, and it changes the digits of
	 * the others, so the way back must give an equal number. The check of the digits comes first, so that a number with
	 * very many digits costs no conversion.
	 *
	 * @return the number in the decimal type of the database; nothing when that type does not keep the number as it is
	 */
	private static Optional<Decimal128> toDecimal(Number number) {
		try {
			BigDecimal exact = switch (number) {
				case BigDecimal decimal -> decimal;
				case BigInteger whole -> new BigDecimal(whole);
				default -> new BigDecimal(number.toString());
			};
			if (exact.precision() > MAX_DIGITS) {
				return Optional.empty();
			}
			Decimal128 stored = new Decimal128(exact);
			return stored.bigDecimalValue().equals(exact) ? Optional.of(stored) : Optional.empty();
		}
		catch (NumberFormatException outsideTheLimits) {
			return Optional.empty();
		}
	}

}
