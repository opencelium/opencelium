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
 * The default JSON provider of Jayway, which reads the maps and the lists that the body gives, with a check of the
 * limits of the evaluation in each access of the walk. A path such as {@code $..*..*..name} on a deep document makes a
 * number of accesses that grows with the power of the depth, and the walk of Jayway has no limit of its own. The
 * exception that the check gives is no failure of the path: the callers of the walk read it as the end of a limit.
 * <p>
 * Jayway asks the provider for each value before a filter compares it, and {@link ComparedValues} examines it there. A
 * list or an object of a filter is a view, which only the filter gets: the walk and the result get the value itself, and
 * a function reads its elements or its text.
 */
final class GuardedJsonProvider extends JsonSmartJsonProvider {

	/**
	 * The walk of Jayway copies the names on the way to a place at each step below them. From this length of a name, some
	 * hundred steps can copy more than the memory limit of the evaluation, so each of them must check it.
	 */
	private static final int LONG_NAME = 1000;

	/**
	 * A function joins the texts of a list in a buffer, which doubles its size again and again, and then copies the
	 * result. Together that is 10 bytes or less for each character, also in a text that needs 2 bytes for each one.
	 */
	private static final int BYTES_OF_A_JOINED_CHARACTER = 10;

	/** A decimal digit has more than 3 bits. */
	private static final int BITS_OF_A_DIGIT = 3;

	private final Supplier<? extends Map<String, Object>> newObject;

	private final EvaluationGuard guard;

	private final ComparedValues compared;

	/** The characters that the functions of the path can join, of all values that they have read until now. */
	private long charactersToJoin;

	/**
	 * @param newObject makes an empty object of the type that the objects of the body have
	 * @param guard     the limits of the evaluation of 1 path
	 * @param compared  the limits of the values that the filters of the path compare
	 */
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

	/**
	 * Makes the object for a list of names, for example {@code $.items[0]['id','name']}. It refers to the values of the
	 * body, so its text form has the same protection as the one of an object of the body.
	 */
	@Override
	public Object createMap() {
		return newObject.get();
	}

	/** Makes the list for the places that a path finds. */
	@Override
	public Object createArray() {
		return new FoundPlaces();
	}

	/**
	 * A path can name 1 value thousands of times, and then the list of its places has much more text than the body. The
	 * function {@code concat()} joins the texts of the list without a check, so the check is here, before it reads them.
	 * The function reads the lists of all its arguments before it joins them, so the check counts them together.
	 * The walk reads only the arrays of the body, and it joins nothing. A function can read such an array too, and
	 * {@link #setArrayIndex} has the check after it.
	 */
	@Override
	public Iterable<?> toIterable(Object obj) {
		guard.check();
		Iterable<?> elements = super.toIterable(ComparedValues.original(obj));
		if (elements instanceof FoundPlaces places) {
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

	/** @return approximately the characters of a text or of a number that can have many digits; 0 for each other value */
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

	/**
	 * Jayway puts the result of a function into a list for each place, and it can make a long text at each of them.
	 * <p>
	 * Only the function {@code append()} writes into an array of the body. All paths of a response read the same body, so
	 * the write would change the values of the next paths, and a few such paths could use all the memory of the JVM.
	 *
	 * @throws UnsupportedOperationException when a function writes into the body; the path then gives no result
	 */
	@Override
	public void setArrayIndex(Object array, int index, Object newValue) {
		if (!(array instanceof FoundPlaces)) {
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
		if (obj instanceof Collection || obj instanceof Map || isLongText(obj)) {
			// A filter now compares the full value, with few accesses to the document.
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

	/** The values at the places that a path finds, or the names of these places. An array of the body has another type. */
	private static final class FoundPlaces extends JsonArray {

		private static final long serialVersionUID = 1L;

	}

	/**
	 * The names of an object, which the function {@code keys()} gives. The function {@code concat()} asks for their text
	 * at each place and joins the texts without a check, so each text checks the limits first and counts for the join.
	 */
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
