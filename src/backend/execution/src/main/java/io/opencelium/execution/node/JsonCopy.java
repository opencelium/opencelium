package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Copies a JSON value. So a node keeps its fields after its preparation when the caller changes the JSON of the workflow,
 * and a caller gets a value with other texts. A text, a number and a boolean do not change, so only the objects and the
 * lists are new.
 */
final class JsonCopy {

	/** Gives the text of the copy for each text of the value. */
	private final UnaryOperator<String> texts;

	/** The objects and the lists whose copies are still empty. */
	private final Deque<Pending> pending = new ArrayDeque<>();

	private JsonCopy(UnaryOperator<String> texts) {
		this.texts = texts;
	}

	static Map<String, ?> of(Map<String, ?> object) {
		JsonCopy copy = new JsonCopy(UnaryOperator.identity());
		Map<String, Object> start = new LinkedHashMap<>();
		copy.fill(start, object);
		copy.complete();
		return start;
	}

	/**
	 * @param value a JSON value
	 * @param texts gives the text of the copy for each text of the value, at each level. The name of a member stays, and an
	 *              exception goes to the caller.
	 */
	static Object of(Object value, UnaryOperator<String> texts) {
		JsonCopy copy = new JsonCopy(texts);
		Object start = copy.started(value);
		copy.complete();
		return start;
	}

	/** The method does not call itself, because a value can have very many levels. */
	private void complete() {
		while (!pending.isEmpty()) {
			switch (pending.pop()) {
				case Pending.OfObject(Map<?, ?> source, Map<String, Object> target) -> fill(target, source);
				case Pending.OfList(List<?> source, List<Object> target) ->
					source.forEach(element -> target.add(started(element)));
			}
		}
	}

	private void fill(Map<String, Object> target, Map<?, ?> source) {
		source.forEach((name, value) -> target.put((String) name, started(value)));
	}

	/** @return the value itself, the other text, or an empty object or list that gets its content later */
	private Object started(Object value) {
		return switch (value) {
			case String text -> texts.apply(text);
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
