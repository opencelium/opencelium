package io.opencelium.execution.path;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.jayway.jsonpath.spi.json.JsonSmartJsonProvider;

/**
 * Each access checks the limits, because the walk of Jayway has none: with a path such as {@code $..*..*..name}, the
 * number of accesses grows with the power of the depth of the document.
 */
final class GuardedJsonProvider extends JsonSmartJsonProvider {

	/**
	 * Jayway copies the names on the way to a place at each step below them. With a name of this length, some hundred
	 * steps can copy more than the memory limit of the evaluation, so each of them must check it.
	 */
	private static final int LONG_NAME = 1000;

	/** The join doubles a buffer again and again and then copies the result: 10 bytes or less for each character. */
	private static final int BYTES_OF_A_JOINED_CHARACTER = 10;

	private static final int BITS_OF_A_DIGIT = 3;

	private final Supplier<? extends Map<String, Object>> newObject;

	private final EvaluationGuard guard;

	private final ComparedValues compared;

	private long charactersToJoin;

	GuardedJsonProvider(Supplier<? extends Map<String, Object>> newObject, EvaluationGuard guard,
			ComparedValues compared) {
		this.newObject = newObject;
		this.guard = guard;
		this.compared = compared;
	}

	@Override
	public boolean isArray(Object obj) {
		guard.check();
		return super.isArray(obj);
	}

	@Override
	public boolean isMap(Object obj) {
		guard.check();
		return super.isMap(obj);
	}

	@Override
	public int length(Object obj) {
		guard.check();
		return super.length(obj);
	}

	/** The object gets values of the body, so its text form needs the same protection as an object of the body. */
	@Override
	public Object createMap() {
		return newObject.get();
	}

	@Override
	public Object createArray() {
		return new FoundPlaces();
	}

	@Override
	public Iterable<?> toIterable(Object obj) {
		guard.check();
		Iterable<?> elements = super.toIterable(ComparedValues.original(obj));
		if (elements instanceof FoundPlaces places) {
			// A path can name 1 value thousands of times, and concat() joins the texts without a check. It reads the
			// lists of all its arguments before it joins them, so the check counts them together.
			checkBeforeTheJoinOf(places.stream().mapToLong(GuardedJsonProvider::charactersOf).sum());
		}
		return elements;
	}

	private void checkBeforeTheJoinOf(long characters) {
		charactersToJoin += characters;
		if (charactersToJoin > EvaluationGuard.LONG_TEXT) {
			guard.checkBefore(charactersToJoin * BYTES_OF_A_JOINED_CHARACTER);
		}
	}

	private static long charactersOf(Object value) {
		return switch (value) {
			case String text -> text.length();
			case BigInteger number -> number.bitLength() / BITS_OF_A_DIGIT;
			case BigDecimal number -> number.precision();
			case null, default -> 0;
		};
	}

	@Override
	public Collection<String> getPropertyKeys(Object obj) {
		guard.check();
		return super.getPropertyKeys(obj);
	}

	@Override
	public Object getArrayIndex(Object obj, int idx) {
		guard.check();
		return super.getArrayIndex(obj, idx);
	}

	@Override
	public Object getMapValue(Object obj, String key) {
		if (key.length() > LONG_NAME) {
			guard.checkEachCall();
		}
		guard.check();
		return super.getMapValue(obj, key);
	}

	@Override
	public void setArrayIndex(Object array, int index, Object newValue) {
		if (!(array instanceof FoundPlaces)) {
			// Only append() writes into an array of the body. All paths of a response read the same body, so the write
			// would change the values of the next paths.
			throw new UnsupportedOperationException("A path cannot change the response.");
		}
		if (isLongText(newValue)) {
			guard.checkNow();
		}
		else {
			guard.check();
		}
		Object value = newValue instanceof Set<?> names ? new FoundNames(names) : ComparedValues.original(newValue);
		super.setArrayIndex(array, index, value);
	}

	@Override
	public Object unwrap(Object obj) {
		// A filter can now compare the full value with few accesses, so the check cannot wait for the 256th one.
		if (obj instanceof Collection || obj instanceof Map || isLongText(obj)) {
			guard.checkNow();
		}
		else {
			guard.check();
		}
		return compared.examined(obj instanceof ResponseDocuments.Links links ? links.headerText() : super.unwrap(obj));
	}

	private static boolean isLongText(Object value) {
		return value instanceof String text && text.length() > EvaluationGuard.LONG_TEXT;
	}

	private static final class FoundPlaces extends JsonArray {

		private static final long serialVersionUID = 1L;

	}

	/** {@code concat()} asks for the text of these names at each place and joins the texts without a check. */
	private final class FoundNames extends AbstractSet<Object> {

		private final Set<?> names;

		FoundNames(Set<?> names) {
			this.names = names;
		}

		@Override
		public Iterator<Object> iterator() {
			return Collections.<Object>unmodifiableSet(names).iterator();
		}

		@Override
		public int size() {
			return names.size();
		}

		@Override
		public String toString() {
			guard.checkNow();
			String text = names.toString();
			checkBeforeTheJoinOf(text.length());
			return text;
		}

	}

}
