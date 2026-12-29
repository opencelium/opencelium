package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A value of the run, or a cursor of an external system, can have the form of a placeholder, of a reference or of an
 * expression. It stays a part of its own in the fields, so that nobody reads it as one.
 */
record RunValue(Object json) {

	/**
	 * The {@code null} of a reference that does not permit a missing value. A JSON body accepts it and a form does not,
	 * and possibly only the send knows the format of the body. So it must stay apart from each other {@code null}.
	 */
	static final RunValue NULL_OF_A_REFERENCE = new RunValue(null);

	static Object of(Object json) {
		return switch (json) {
			case String _, Map<?, ?> _, List<?> _ -> new RunValue(json);
			case null, default -> json;
		};
	}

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

	static boolean isObjectOrList(Object value) {
		return switch (value) {
			case Map<?, ?> _, List<?> _, RunValue(Map<?, ?> _), RunValue(List<?> _) -> true;
			case null, default -> false;
		};
	}

	static Object jsonOf(Object value, UnaryOperator<String> texts) {
		return JsonCopy.of(value, part -> switch (part) {
			case String text -> texts.apply(text);
			case RunText text -> text.with(texts);
			case RunValue(Object json) -> json;
			case null, default -> part;
		});
	}

	/** Without the value, which can be a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RunValue[]";
	}

}
