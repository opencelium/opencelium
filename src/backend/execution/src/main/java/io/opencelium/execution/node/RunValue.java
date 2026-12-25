package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A text, an object or a list that is no text of the workflow: a value of the run, or a cursor of an external system. It
 * can have the form of a placeholder, of a reference or of an expression. So it stays a part of its own in the fields
 * of a node, and a writer takes the JSON value out of it only when nobody reads its text again.
 *
 * @param json a {@link String}, a {@link Map} or a {@link List}; {@code null} only for {@link #NULL_OF_A_REFERENCE}
 */
record RunValue(Object json) {

	/**
	 * The value {@code null} of a reference that does not permit a missing value. A JSON body accepts it, and a form does
	 * not. So the value stays apart from each other {@code null} until the send, which can be the first one to know the
	 * format of the body.
	 */
	static final RunValue NULL_OF_A_REFERENCE = new RunValue(null);

	/** @return the value for a field of a node. A number, a boolean and {@code null} have no text, so they stay the same. */
	static Object of(Object json) {
		return switch (json) {
			case String _, Map<?, ?> _, List<?> _ -> new RunValue(json);
			case null, default -> json;
		};
	}

	/**
	 * Gives a caller the first level of a value.
	 *
	 * @param value a value of a field of a node
	 * @return an object or a list of the run as a new {@link Map} or {@link List}, in which each value is one of the run;
	 *         each other value as it is
	 */
	static Object opened(Object value) {
		return switch (value) {
			case RunValue(Map<?, ?> object) -> {
				Map<String, Object> members = new LinkedHashMap<>();
				object.forEach((name, member) -> members.put((String) name, of(member)));
				yield members;
			}
			case RunValue(List<?> list) -> {
				List<Object> elements = new ArrayList<>(list.size());
				list.forEach(element -> elements.add(of(element)));
				yield elements;
			}
			case null, default -> value;
		};
	}

	/** @return {@code true} for an object and for a list, of the workflow or of the run */
	static boolean isObjectOrList(Object value) {
		return switch (value) {
			case Map<?, ?> _, List<?> _, RunValue(Map<?, ?> _), RunValue(List<?> _) -> true;
			case null, default -> false;
		};
	}

	/**
	 * @param value a value of a field of a node, without an {@link OpenValue} at any depth
	 * @param texts gives the text that goes into the JSON value for each text of the node
	 * @return the JSON value of the field; each value of the run is in it as it is
	 */
	static Object jsonOf(Object value, UnaryOperator<String> texts) {
		return JsonCopy.of(value, part -> switch (part) {
			case String text -> texts.apply(text);
			case RunText text -> text.with(texts);
			case RunValue(Object json) -> json;
			case null, default -> part;
		});
	}

	/** Without the value: it can be a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "RunValue[]";
	}

}
