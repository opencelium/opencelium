package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * The place of a JSON value in 1 field of a node: the names of the members and the indexes of the elements from the
 * field down to the value. A place knows only its name and the place around it. So the places of a value with very many
 * levels need little memory, and only an error writes the full path.
 */
final class JsonPlace {

	private final NodeField field;

	/** {@code null} for the full field. */
	private final JsonPlace around;

	/** {@code null} for the full field. */
	private final String name;

	private JsonPlace(NodeField field, JsonPlace around, String name) {
		this.field = field;
		this.around = around;
		this.name = name;
	}

	static JsonPlace ofFull(NodeField field) {
		return new JsonPlace(field, null, null);
	}

	/** @param name the name of a member of the object at this place, or the index of an element of the list there */
	JsonPlace inside(String name) {
		return new JsonPlace(field, this, name);
	}

	/** @return the field with the value */
	NodeField field() {
		return field;
	}

	/** @return the value at this place as a field of its own, for an error */
	NodeField asField() {
		return field.partAt(names());
	}

	/** @return the JSON Pointer of the value in the node */
	String pointer() {
		return field.pointer() + NodeField.pointerOf(names());
	}

	/** @return the names from the field down to the value; empty for the full field */
	List<String> names() {
		Deque<String> names = new ArrayDeque<>();
		for (JsonPlace place = this; place.around != null; place = place.around) {
			names.addFirst(place.name);
		}
		return List.copyOf(names);
	}

}
