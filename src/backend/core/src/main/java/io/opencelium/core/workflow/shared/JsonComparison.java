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

public final class JsonComparison {

	private JsonComparison() {
	}

	/** Without recursion, because it also compares a workflow whose levels no rule has examined yet. */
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

	private record Pair(Object one, Object other) {

		boolean isSameWithoutParts() {
			return switch (one) {
				case Map<?, ?> object -> other instanceof Map<?, ?> otherObject
						&& object.keySet().equals(otherObject.keySet());
				case List<?> list -> other instanceof List<?> otherList && list.size() == otherList.size();
				// The JSON parser and the database can give 1 number in 2 Java types or with different digits.
				case Number number -> other instanceof Number otherNumber
						&& decimalOf(number).compareTo(decimalOf(otherNumber)) == 0;
				case null, default -> Objects.equals(one, other);
			};
		}

		boolean hasParts() {
			return one instanceof Map<?, ?> || one instanceof List<?>;
		}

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

		/** Without the 2 values: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Pair";
		}

	}

}
