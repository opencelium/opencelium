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

final class JsonCopy {

	private final BiFunction<Object, JsonPlace, Object> values;

	private final Deque<Incomplete> incomplete = new ArrayDeque<>();

	private JsonCopy(BiFunction<Object, JsonPlace, Object> values) {
		this.values = values;
	}

	/**
	 * The copy goes on into an object or a list only when {@code values} gives the same object back. So nothing looks
	 * for a reference or a placeholder in a value of the run.
	 */
	static Object of(Object value, JsonPlace place, BiFunction<Object, JsonPlace, Object> values) {
		return new JsonCopy(values).copyOf(value, place);
	}

	static Object of(Object value, UnaryOperator<Object> values) {
		return of(value, JsonPlace.ofFull(NodeField.BODY), (part, _) -> values.apply(part));
	}

	/** Without recursion: a body with too many levels must give an error of the node, and must not fill the stack. */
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

	private sealed interface Incomplete {

		record OfObject(Iterator<? extends Map.Entry<?, ?>> source, Map<String, Object> copy,
				JsonPlace place) implements Incomplete {

		}

		record OfList(Iterator<?> source, List<Object> copy, JsonPlace place) implements Incomplete {

		}

	}

}
