package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import io.opencelium.core.workflow.shared.WorkflowBody;

/**
 * A collection of parts must compare them by identity: {@code hashCode} and {@code equals} of this record go through
 * the full body.
 */
record JsonPart(JsonPart parent, Object step, Object value) {

	static JsonPart of(WorkflowBody body) {
		return new JsonPart(null, null, body.fields());
	}

	boolean isObject() {
		return value instanceof Map<?, ?>;
	}

	boolean isList() {
		return value instanceof List<?>;
	}

	boolean has(String key) {
		return value instanceof Map<?, ?> object && object.containsKey(key);
	}

	/** The value is {@code null} for a missing key and for a JSON {@code null}: only {@link #has} tells them apart. */
	JsonPart at(String key) {
		return new JsonPart(this, key, value instanceof Map<?, ?> object ? object.get(key) : null);
	}

	Stream<JsonPart> children() {
		return value instanceof Map<?, ?> object
				? object.entrySet().stream().map(entry -> new JsonPart(this, entry.getKey(), entry.getValue()))
				: elements();
	}

	Stream<JsonPart> elements() {
		return value instanceof List<?> list
				? IntStream.range(0, list.size()).mapToObj(i -> new JsonPart(this, i, list.get(i))) : Stream.empty();
	}

	List<JsonPart> path() {
		return Stream.iterate(this, part -> part.parent != null, JsonPart::parent).toList().reversed();
	}

	List<String> steps() {
		return path().stream().map(part -> String.valueOf(part.step)).toList();
	}

	/** Without the keys and the value: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "JsonPart[steps=" + steps().size() + "]";
	}

}
