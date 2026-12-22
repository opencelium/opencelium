package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import io.opencelium.core.workflow.shared.WorkflowBody;

/**
 * 1 value of the body of a workflow with its place in the body. A rule gives the part to an error, and only the error
 * builds the text of the place, so the examination of a large body makes no text for a correct part.
 *
 * @param parent the object or the list that holds the value; {@code null} for the body itself
 * @param step   the key of the value in its object, a {@link String}, or its index in its list, an {@link Integer};
 *               {@code null} for the body itself
 * @param value  the value as the body gives it; {@code null} for a JSON {@code null} and for a missing field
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

	/** @return {@code true} when the value is an object with the key, also when the value of the key is {@code null} */
	boolean has(String key) {
		return value instanceof Map<?, ?> object && object.containsKey(key);
	}

	/** @return the part at the key of this object; for a missing key, its place without a value */
	JsonPart at(String key) {
		return new JsonPart(this, key, value instanceof Map<?, ?> object ? object.get(key) : null);
	}

	/** @return the parts of this object or of this list, in the order of the body; none for each other value */
	Stream<JsonPart> children() {
		return value instanceof Map<?, ?> object
				? object.entrySet().stream().map(entry -> new JsonPart(this, entry.getKey(), entry.getValue()))
				: elements();
	}

	/** @return the elements of this list, in the order of the body; none for each other value, also for an object */
	Stream<JsonPart> elements() {
		return value instanceof List<?> list
				? IntStream.range(0, list.size()).mapToObj(i -> new JsonPart(this, i, list.get(i))) : Stream.empty();
	}

	/** @return the parts from the body to this value, without the body and with this value; none for the body itself */
	List<JsonPart> path() {
		return Stream.iterate(this, part -> part.parent != null, JsonPart::parent).toList().reversed();
	}

	/** @return the keys and the indexes from the body to this value; empty for the body itself */
	List<String> steps() {
		return path().stream().map(part -> String.valueOf(part.step)).toList();
	}

	/** Only the number of steps: a value can be a credential. */
	@Override
	public String toString() {
		return "JsonPart[steps=" + steps().size() + "]";
	}

}
