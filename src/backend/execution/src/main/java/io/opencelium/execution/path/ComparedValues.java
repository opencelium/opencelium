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
 * Jayway converts a compared value: a text of digits to a number, and in a list also a text to JSON or to a path. No
 * check can stop a conversion or a comparison, so the evaluation ends before a value above a limit.
 */
final class ComparedValues {

	private static final int MAX_DIGITS = 100;

	private static final int MAX_JSON_LENGTH = 10_000;

	private static final int MAX_PATH_LENGTH = 500;

	/** For a search with a text of the document: its time grows with the product of the 2 lengths. */
	private static final int MAX_SEARCH_LENGTH = 10_000;

	/** For a search with a text of the path, which has 500 characters or less: 1 search takes less than 1 second. */
	private static final int MAX_SEARCH_LENGTH_FOR_A_LITERAL = 1_000_000;

	private static final String CONTAINS = "CONTAINS";

	private static final int MAX_LIST_SIZE = 10_000;

	/** Jayway also permits a {@code !} before the path on the right side. */
	private static final Pattern CONTAINS_A_PATH = Pattern.compile(CONTAINS + "[ !]*[$@]");

	private static final String FILTER = "?";

	/** {@link BigDecimal} reads all digits before it refuses a text, so a text that is no number has the limit too. */
	private static final Pattern FIRST_DIGITS = Pattern.compile(
			"[+-]?(\\p{Nd}{0," + (MAX_DIGITS + 1) + "})\\.?(\\p{Nd}{0," + (MAX_DIGITS + 1) + "})");

	private final EvaluationGuard guard;

	private final boolean hasFilter;

	private final int maxTextLength;

	private boolean listConverted;

	ComparedValues(InvokerPath path, EvaluationGuard guard) {
		this.guard = guard;
		this.hasFilter = path.jsonPath().contains(FILTER);
		// As Jayway, which also reads a dotless i as I: another way to ignore the case can miss the operator, and the
		// texts that it searches then have no limit.
		String upperCasePath = path.jsonPath().toUpperCase(Locale.ROOT);
		this.maxTextLength = maxTextLengthOf(upperCasePath);
	}

	private static int maxTextLengthOf(String upperCasePath) {
		if (CONTAINS_A_PATH.matcher(upperCasePath).find()) {
			return MAX_SEARCH_LENGTH;
		}
		return upperCasePath.contains(CONTAINS) ? MAX_SEARCH_LENGTH_FOR_A_LITERAL : Integer.MAX_VALUE;
	}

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
	 * A collection of the JVM compares all values in 1 step, and a path can give many more values than the body has.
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
			if (element != otherElement && !areEqual(element, otherElement)) {
				return false;
			}
		}
		return true;
	}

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

	private static boolean isLongerThan(int maxLength, String text) {
		return text.length() > maxLength && text.codePointCount(0, text.length()) > maxLength;
	}

	private ValueNode nodeOf(Object element) {
		if (element instanceof Map || element instanceof List) {
			guard.check();
			return ValueNode.createJsonNode(viewOf(element));
		}
		if (element instanceof String text) {
			if (text.length() > EvaluationGuard.LONG_TEXT) {
				guard.checkNow();
			}
			// Before the conversion, which reads the text as a path or as JSON.
			examineStart(text.trim());
		}
		// Jayway removes 2 quotes around a text and replaces its escapes: the limits below are for the result.
		ValueNode node = ValueNode.toValueNode(element);
		examine(node.isStringNode() ? node.asStringNode().getString() : element);
		return node;
	}

	private void examineStart(String trimmed) {
		switch (trimmed.isEmpty() ? ' ' : trimmed.charAt(0)) {
			case '$', '@' -> examineLength(trimmed, MAX_PATH_LENGTH);
			case '[', '{' -> examineLength(trimmed, MAX_JSON_LENGTH);
			default -> {
			}
		}
	}

	/** The compiled path of 1 text of 500 characters can use some MB, so each of these texts has its own check. */
	private void examineLength(String text, int maxLength) {
		guard.checkNow();
		if (isLongerThan(maxLength, text)) {
			guard.endAtComparison();
		}
	}

	/**
	 * Jayway uses the iterator only to convert the elements, and it keeps a converted element. An operator of 2 lists
	 * converts the right one first, so a second list without a compared value before it is the left one, whose elements
	 * then check the limits at each comparison.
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

		/** The text of the object itself, because {@code concat()} gives it as its result. */
		@Override
		public String toString() {
			return object.toString();
		}

	}

	/** 2 lists of 10,000 elements have 100,000,000 comparisons. */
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
