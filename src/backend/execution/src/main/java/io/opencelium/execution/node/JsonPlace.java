package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Writes its path only for a caller that asks. A few long names can be around very many values, and the paths of all of
 * them together could need gigabytes.
 */
final class JsonPlace {

	private final NodeField field;

	private final JsonPlace around;

	private final String name;

	private JsonPlace(NodeField field, JsonPlace around, String name) {
		this.field = field;
		this.around = around;
		this.name = name;
	}

	static JsonPlace ofFull(NodeField field) {
		return new JsonPlace(field, null, null);
	}

	JsonPlace inside(String name) {
		return new JsonPlace(field, this, name);
	}

	NodeField field() {
		return field;
	}

	NodeField asField() {
		return field.partAt(names());
	}

	String pointer() {
		return field.pointer() + NodeField.pointerOf(names());
	}

	List<String> names() {
		Deque<String> names = new ArrayDeque<>();
		for (JsonPlace place = this; place.around != null; place = place.around) {
			names.addFirst(place.name);
		}
		return List.copyOf(names);
	}

}
