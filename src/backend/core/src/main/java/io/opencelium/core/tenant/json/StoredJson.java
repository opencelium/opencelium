package io.opencelium.core.tenant.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.bson.types.Decimal128;

/** No exception shows a part of the value, because the value can be confidential. */
public final class StoredJson {

	public static final int MAX_DIGITS = 34;

	/** The database client reads this key as the name of a Java class. */
	private static final String CLASS_KEY = "_class";

	private static final String OPERATOR_START = "$";

	/** A key that starts with the mark gets a second one, so that 2 keys never have 1 stored key. */
	private static final String MARK = "%";

	private StoredJson() {
	}

	/**
	 * Also {@code false} for some numbers with few digits, for example {@code 1E+6144}: the decimal type of the
	 * database changes the zeros at their end.
	 */
	public static boolean keepsNumber(Number number) {
		return number instanceof Integer || number instanceof Long || toDecimal(number).isPresent();
	}

	/**
	 * UTF-8 has no form for half of a surrogate pair: the database keeps U+FFFD, and 2 keys of 1 object could become
	 * the same.
	 */
	public static boolean keepsText(String text) {
		return text.codePoints().noneMatch(codePoint -> Character.getType(codePoint) == Character.SURROGATE);
	}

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
	 * The conversion changes the digits of some numbers without an error, so the way back must give an equal number.
	 * The check of the digits comes first, because the conversion of very many digits is expensive.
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
