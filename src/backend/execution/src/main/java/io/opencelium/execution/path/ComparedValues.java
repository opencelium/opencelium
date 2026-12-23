package io.opencelium.execution.path;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jayway.jsonpath.Predicate.PredicateContext;
import com.jayway.jsonpath.internal.filter.ValueNode;

/**
 * The limits of the values that the filters of 1 path compare. Jayway converts a compared value before the comparison:
 * a number and a text of digits to a decimal number, and in a list also a text that looks like a JSON array, a JSON
 * object or a path. No check of {@link EvaluationGuard} can stop a conversion or a comparison, and the comparison of 2
 * lists repeats them for each pair of elements. So the class ends the evaluation before a value above a limit.
 * <p>
 * The class compares 2 lists and 2 objects itself, with a check for each value in them. A path can name 1 place many
 * times, so a list can have much more values than the body, and the comparison of the JVM reads all of them in 1 step.
 * <p>
 * {@link GuardedJsonProvider} gives each compared value to {@link #examined}, and the class examines an element of a
 * list only when Jayway converts it. A value that no filter compares has only the limits of the body.
 * <p>
 * An object of the class is for 1 evaluation of 1 path, on the thread of the guard.
 */
final class ComparedValues {

	/** The digits of the longest number, also at the start of a text. */
	private static final int MAX_DIGITS = 100;

	/** The length of the longest text in a list that Jayway reads as JSON, in characters. */
	private static final int MAX_JSON_LENGTH = 10_000;

	/** The length of the longest text in a list that Jayway reads as a path: the limit of a path of an invoker. */
	private static final int MAX_PATH_LENGTH = 500;

	/**
	 * The length of the longest text when the path searches a text of the document in another one, in characters. The time
	 * of a search grows with the product of the 2 lengths.
	 */
	private static final int MAX_SEARCH_LENGTH = 10_000;

	/**
	 * The length of the longest text when the path searches its own text in it, in characters. A path has 500 characters
	 * or less, so 1 search takes less than 1 second.
	 */
	private static final int MAX_SEARCH_LENGTH_FOR_A_LITERAL = 1_000_000;

	private static final String CONTAINS = "CONTAINS";

	/** The elements of the longest list. Some operators compare each element of a list with each one of another list. */
	private static final int MAX_LIST_SIZE = 10_000;

	/** The operator {@code contains} with a path on its right side, in capital letters. Jayway permits a {@code !} there. */
	private static final Pattern CONTAINS_A_PATH = Pattern.compile(CONTAINS + "[ !]*[$@]");

	/** A filter starts with this character. A name can hold it too, and then the path gets the limits of a filter. */
	private static final String FILTER = "?";

	/**
	 * The first digits of a text, until 1 digit above the limit. {@link BigDecimal} reads all of them before it refuses a
	 * text that is no number, so such a text has the limit too.
	 */
	private static final Pattern FIRST_DIGITS = Pattern.compile(
			"[+-]?(\\p{Nd}{0," + (MAX_DIGITS + 1) + "})\\.?(\\p{Nd}{0," + (MAX_DIGITS + 1) + "})");

	private final EvaluationGuard guard;

	private final boolean hasFilter;

	/** The length of the longest text that a filter of the path compares. */
	private final int maxTextLength;

	/** Jayway has converted 1 list since it read the last compared value. */
	private boolean listConverted;

	/**
	 * @param path  the path
	 * @param guard ends the evaluation at a value above a limit
	 */
	ComparedValues(InvokerPath path, EvaluationGuard guard) {
		this.guard = guard;
		this.hasFilter = path.jsonPath().contains(FILTER);
		// Jayway reads the name of an operator in the same way.
		String upperCasePath = path.jsonPath().toUpperCase(Locale.ROOT);
		this.maxTextLength = maxTextLengthOf(upperCasePath);
	}

	private static int maxTextLengthOf(String upperCasePath) {
		if (CONTAINS_A_PATH.matcher(upperCasePath).find()) {
			return MAX_SEARCH_LENGTH;
		}
		return upperCasePath.contains(CONTAINS) ? MAX_SEARCH_LENGTH_FOR_A_LITERAL : Integer.MAX_VALUE;
	}

	/**
	 * Examines a value before a filter compares it.
	 *
	 * @param value a value of the document or the result of a function
	 * @return the value; for a list and for an object that a filter compares, a view of it with a check in each
	 *         comparison, and the view of a list examines each element that Jayway converts
	 * @throws PathComparisonLimitException when the value is a number or a text above the limit
	 */
	Object examined(Object value) {
		if (!hasFilter) {
			return value;
		}
		if (value instanceof List<?> list) {
			listConverted = false;
			return viewOf(list);
		}
		examine(value);
		return viewOf(value);
	}

	/** @return the list or the object of the document when the value is a view of {@link #examined}; else the value */
	static Object original(Object value) {
		return switch (value) {
			case ComparedList compared -> compared.list;
			case ComparedObject compared -> compared.object;
			case null, default -> value;
		};
	}

	private Object viewOf(Object value) {
		return switch (value) {
			case ComparedList view -> view;
			case ComparedObject view -> view;
			case List<?> list -> new ComparedList(list);
			case Map<?, ?> object -> new ComparedObject(object);
			case null, default -> value;
		};
	}

	/**
	 * Compares 2 values of the document as the collections of the JVM do. The right one can also be a list or an object
	 * that is a literal of the path. The method calls itself for each level.
	 */
	private boolean areEqual(Object left, Object right) {
		if (left == right) {
			return true;
		}
		if (left instanceof List<?> list) {
			return right instanceof List<?> other && haveEqualElements(list, other);
		}
		if (left instanceof Map<?, ?> object) {
			return right instanceof Map<?, ?> other && haveEqualNames(object, other);
		}
		return left != null && left.equals(right);
	}

	private boolean haveEqualElements(List<?> list, List<?> other) {
		if (list.size() != other.size()) {
			return false;
		}
		Iterator<?> others = other.iterator();
		for (Object element : list) {
			guard.check();
			Object otherElement = others.next();
			// Many of the equal values are 1 object, for example the small numbers, and they need no call.
			if (element != otherElement && !areEqual(element, otherElement)) {
				return false;
			}
		}
		return true;
	}

	/** The order of the names is of no importance. */
	private boolean haveEqualNames(Map<?, ?> object, Map<?, ?> other) {
		if (object.size() != other.size()) {
			return false;
		}
		for (Map.Entry<?, ?> entry : object.entrySet()) {
			guard.check();
			if (!other.containsKey(entry.getKey()) || !areEqual(entry.getValue(), other.get(entry.getKey()))) {
				return false;
			}
		}
		return true;
	}

	private void examine(Object value) {
		guard.check();
		boolean aboveLimit = switch (value) {
			case BigInteger integer -> new BigDecimal(integer).precision() > MAX_DIGITS;
			case BigDecimal decimal -> decimal.precision() > MAX_DIGITS;
			case String text -> startsWithLongNumber(text) || isLongerThan(maxTextLength, text);
			case null, default -> false;
		};
		if (aboveLimit) {
			guard.endAtComparison();
		}
	}

	private static boolean startsWithLongNumber(String text) {
		if (text.length() <= MAX_DIGITS) {
			return false;
		}
		Matcher digits = FIRST_DIGITS.matcher(text);
		return digits.lookingAt() && digits.group(1).length() + digits.group(2).length() > MAX_DIGITS;
	}

	/** A character outside the Basic Multilingual Plane is 1 character, as in the other limits of a path. */
	private static boolean isLongerThan(int maxLength, String text) {
		return text.length() > maxLength && text.codePointCount(0, text.length()) > maxLength;
	}

	/**
	 * Converts an element of a list as Jayway does. For a text, Jayway removes 2 quotes around it and replaces its
	 * escapes, so the class examines the text after that. This makes copies of the text, so a long text has its own
	 * check. An object or an array becomes a view.
	 */
	private ValueNode nodeOf(Object element) {
		if (element instanceof Map || element instanceof List) {
			guard.check();
			return ValueNode.createJsonNode(viewOf(element));
		}
		if (element instanceof String text) {
			if (text.length() > EvaluationGuard.LONG_TEXT) {
				guard.checkNow();
			}
			examineStart(text.trim());
		}
		ValueNode node = ValueNode.toValueNode(element);
		examine(node.isStringNode() ? node.asStringNode().getString() : element);
		return node;
	}

	/** Jayway reads a text of a list as a path or as JSON when its first character after the spaces is the one of it. */
	private void examineStart(String trimmed) {
		switch (trimmed.isEmpty() ? ' ' : trimmed.charAt(0)) {
			case '$', '@' -> examineLength(trimmed, MAX_PATH_LENGTH);
			case '[', '{' -> examineLength(trimmed, MAX_JSON_LENGTH);
			default -> {
				// The text stays a text.
			}
		}
	}

	private void examineLength(String text, int maxLength) {
		// The compiled path of 1 text of 500 characters can use some MB, so each of these texts has a check.
		guard.checkNow();
		if (isLongerThan(maxLength, text)) {
			guard.endAtComparison();
		}
	}

	/**
	 * A list that a filter compares. Jayway reads the elements with the iterator only to convert them, and it keeps an
	 * element that is converted, so the iterator examines and converts them. The operators of 2 lists convert the right
	 * list first and then the left one, and each other operator converts 1 list. So a second list without a compared
	 * value before it is the left one, whose elements Jayway asks for each comparison.
	 */
	private final class ComparedList extends AbstractList<Object> implements RandomAccess {

		private final List<?> list;

		ComparedList(List<?> list) {
			this.list = list;
		}

		@Override
		public Object get(int index) {
			return list.get(index);
		}

		@Override
		public int size() {
			return list.size();
		}

		@Override
		public Iterator<Object> iterator() {
			if (list.size() > MAX_LIST_SIZE) {
				guard.endAtComparison();
			}
			boolean left = listConverted;
			listConverted = true;
			Iterator<?> elements = list.iterator();
			return new Iterator<>() {

				@Override
				public boolean hasNext() {
					return elements.hasNext();
				}

				@Override
				public Object next() {
					ValueNode node = nodeOf(elements.next());
					return left ? new GuardedNode(node, guard) : node;
				}

			};
		}

		@Override
		public boolean equals(Object other) {
			return areEqual(list, original(other));
		}

		@Override
		public int hashCode() {
			return list.hashCode();
		}

		/** Only the size: an element can be a credential. */
		@Override
		public String toString() {
			return "ComparedList[size=" + list.size() + "]";
		}

	}

	/** An object that a filter compares. Jayway reads nothing of it, but a function can join its text. */
	private final class ComparedObject extends AbstractMap<Object, Object> {

		private final Map<?, ?> object;

		ComparedObject(Map<?, ?> object) {
			this.object = object;
		}

		@Override
		public Set<Map.Entry<Object, Object>> entrySet() {
			return Collections.<Object, Object>unmodifiableMap(object).entrySet();
		}

		@Override
		public boolean equals(Object other) {
			return areEqual(object, original(other));
		}

		@Override
		public int hashCode() {
			return object.hashCode();
		}

		/** The text of the object itself, because the function {@code concat()} gives it as its result. */
		@Override
		public String toString() {
			return object.toString();
		}

	}

	/**
	 * An element of the left list of an operator of 2 lists, with a check of the limits in each comparison: 2 lists of
	 * 10,000 elements have 100,000,000 comparisons.
	 */
	private static final class GuardedNode extends ValueNode {

		private final ValueNode node;

		private final EvaluationGuard guard;

		GuardedNode(ValueNode node, EvaluationGuard guard) {
			this.node = node;
			this.guard = guard;
		}

		@Override
		public Class<?> type(PredicateContext context) {
			return node.type(context);
		}

		@Override
		public boolean equals(Object other) {
			guard.check();
			return node.equals(other);
		}

		@Override
		public int hashCode() {
			return node.hashCode();
		}

	}

}
