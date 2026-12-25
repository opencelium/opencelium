package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

/**
 * Copies a JSON value and changes values in it. So a node keeps its fields after its preparation when the caller changes
 * the JSON of the workflow, and an execution of the node changes only its own copy. A text, a number and a boolean do
 * not change, so only the objects and the lists are new.
 */
final class JsonCopy {

	private final BiFunction<Object, JsonPlace, Object> values;

	/** The objects and the lists whose copies are not complete, the inner one first. */
	private final Deque<Incomplete> incomplete = new ArrayDeque<>();

	private JsonCopy(BiFunction<Object, JsonPlace, Object> values) {
		this.values = values;
	}

	/**
	 * @param value  a JSON value
	 * @param place  the place of the value
	 * @param values gets each value with its place, in the order of the JSON text, and gives the value of the copy. When it
	 *               gives the same object or the same list, it then gets each value in it. Another value goes into the copy
	 *               as it is, and nothing reads the values in it. The name of a member stays, and an exception goes to the
	 *               caller.
	 */
	static Object of(Object value, JsonPlace place, BiFunction<Object, JsonPlace, Object> values) {
		return new JsonCopy(values).copyOf(value, place);
	}

	/** A copy as {@link #of(Object, JsonPlace, BiFunction)} gives it, for values that do not depend on their place. */
	static Object of(Object value, UnaryOperator<Object> values) {
		return of(value, JsonPlace.ofFull(NodeField.BODY), (part, _) -> values.apply(part));
	}

	/** The method does not call itself, because a value can have very many levels. */
	private Object copyOf(Object value, JsonPlace place) {
		Object copy = started(value, place);
		while (!incomplete.isEmpty()) {
			switch (incomplete.peek()) {
				case Incomplete.OfObject object when object.source().hasNext() -> {
					Map.Entry<?, ?> member = object.source().next();
					String name = (String) member.getKey();
					object.copy().put(name, started(member.getValue(), object.place().inside(name)));
				}
				case Incomplete.OfList list when list.source().hasNext() -> {
					JsonPlace next = list.place().inside(Integer.toString(list.copy().size()));
					list.copy().add(started(list.source().next(), next));
				}
				case Incomplete.OfObject _, Incomplete.OfList _ -> incomplete.pop();
			}
		}
		return copy;
	}

	/** @return the value of the copy; an object or a list gets its content later */
	private Object started(Object value, JsonPlace place) {
		Object changed = values.apply(value, place);
		if (changed != value) {
			return changed;
		}
		return switch (value) {
			case Map<?, ?> object -> {
				Map<String, Object> copy = new LinkedHashMap<>();
				incomplete.push(new Incomplete.OfObject(object.entrySet().iterator(), copy, place));
				yield copy;
			}
			case List<?> list -> {
				List<Object> copy = new ArrayList<>(list.size());
				incomplete.push(new Incomplete.OfList(list.iterator(), copy, place));
				yield copy;
			}
			case null, default -> value;
		};
	}

	/** An object or a list, and its copy with the values until now. */
	private sealed interface Incomplete {

		record OfObject(Iterator<? extends Map.Entry<?, ?>> source, Map<String, Object> copy,
				JsonPlace place) implements Incomplete {

		}

		record OfList(Iterator<?> source, List<Object> copy, JsonPlace place) implements Incomplete {

		}

	}

}
