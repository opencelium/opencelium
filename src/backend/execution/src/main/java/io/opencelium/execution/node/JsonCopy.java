package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Copies a JSON value, so that a node keeps its fields after its preparation when the caller changes the JSON of the
 * workflow. A text, a number and a boolean do not change, so only the objects and the lists are new.
 */
final class JsonCopy {

	/** The objects and the lists whose copies are still empty. */
	private final Deque<Pending> pending = new ArrayDeque<>();

	private JsonCopy() {
	}

	/** The method does not call itself, because a value can have very many levels. */
	static Map<String, ?> of(Map<String, ?> object) {
		JsonCopy copy = new JsonCopy();
		Map<String, Object> start = new LinkedHashMap<>();
		copy.fill(start, object);
		while (!copy.pending.isEmpty()) {
			switch (copy.pending.pop()) {
				case Pending.OfObject(Map<?, ?> source, Map<String, Object> target) -> copy.fill(target, source);
				case Pending.OfList(List<?> source, List<Object> target) ->
					source.forEach(element -> target.add(copy.started(element)));
			}
		}
		return start;
	}

	private void fill(Map<String, Object> target, Map<?, ?> source) {
		source.forEach((name, value) -> target.put((String) name, started(value)));
	}

	/** @return the value itself, or an empty object or list that gets its content later */
	private Object started(Object value) {
		return switch (value) {
			case Map<?, ?> object -> {
				Map<String, Object> target = new LinkedHashMap<>();
				pending.push(new Pending.OfObject(object, target));
				yield target;
			}
			case List<?> list -> {
				List<Object> target = new ArrayList<>(list.size());
				pending.push(new Pending.OfList(list, target));
				yield target;
			}
			case null, default -> value;
		};
	}

	/** An object or a list of the JSON of the caller, and its copy. */
	private sealed interface Pending {

		record OfObject(Map<?, ?> source, Map<String, Object> target) implements Pending {

		}

		record OfList(List<?> source, List<Object> target) implements Pending {

		}

	}

}
