package io.opencelium.core.workflow.shared;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The comparison of 2 JSON values. 2 values from 2 readers can hold 1 number in 2 Java types or with different digits,
 * for example 1 and 1.0, so the comparison uses the value of a number. The order of the keys of an object has no effect,
 * and a key with {@code null} and a missing key are different. The comparison uses no recursion, so a value can have any
 * number of levels.
 */
public final class JsonComparison {

	private JsonComparison() {
	}

	/**
	 * @param one   a JSON value; {@code null} for a JSON {@code null}
	 * @param other the other JSON value
	 * @return {@code true} when the 2 are the same JSON value, at each depth
	 */
	public static boolean isSameValue(Object one, Object other) {
		Deque<Iterator<Pair>> open = new ArrayDeque<>();
		open.push(Stream.of(new Pair(one, other)).iterator());
		while (!open.isEmpty()) {
			if (!open.peek().hasNext()) {
				open.pop();
				continue;
			}
			Pair pair = open.peek().next();
			if (!pair.isSameWithoutParts()) {
				return false;
			}
			if (pair.hasParts()) {
				open.push(pair.parts().iterator());
			}
		}
		return true;
	}

	/** The 2 values at the same place. */
	private record Pair(Object one, Object other) {

		/** For 2 objects only their keys, and for 2 lists only the number of their elements. */
		boolean isSameWithoutParts() {
			return switch (one) {
				case Map<?, ?> object -> other instanceof Map<?, ?> otherObject
						&& object.keySet().equals(otherObject.keySet());
				case List<?> list -> other instanceof List<?> otherList && list.size() == otherList.size();
				case Number number -> other instanceof Number otherNumber
						&& decimalOf(number).compareTo(decimalOf(otherNumber)) == 0;
				case null, default -> Objects.equals(one, other);
			};
		}

		boolean hasParts() {
			return one instanceof Map<?, ?> || one instanceof List<?>;
		}

		/** The parts of 2 objects with the same keys, or of 2 lists with the same number of elements. */
		Stream<Pair> parts() {
			if (one instanceof Map<?, ?> object && other instanceof Map<?, ?> otherObject) {
				return object.entrySet().stream().map(part -> new Pair(part.getValue(), otherObject.get(part.getKey())));
			}
			List<?> list = (List<?>) one;
			List<?> otherList = (List<?>) other;
			return IntStream.range(0, list.size()).mapToObj(i -> new Pair(list.get(i), otherList.get(i)));
		}

		private static BigDecimal decimalOf(Number number) {
			return number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
		}

		/** Without the 2 values: a value can be a credential. */
		@Override
		public String toString() {
			return "Pair";
		}

	}

}
