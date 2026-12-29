package io.opencelium.execution.path;

import java.util.ArrayList;

class JsonArray extends ArrayList<Object> {

	private static final long serialVersionUID = 1L;

	/** As {@link JsonObject#toString()} says. */
	@Override
	public String toString() {
		return "JsonArray[size=" + size() + ", identity=" + System.identityHashCode(this) + "]";
	}

}
