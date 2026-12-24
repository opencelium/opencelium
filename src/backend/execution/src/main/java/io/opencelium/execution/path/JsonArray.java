package io.opencelium.execution.path;

import java.util.ArrayList;

/** An array of a JSON body for a run. It is a list in each other way, but its text form holds no part of the body. */
class JsonArray extends ArrayList<Object> {

	private static final long serialVersionUID = 1L;

	/** The size and the identity, for the reasons of {@link JsonObject}. */
	@Override
	public String toString() {
		return "JsonArray[size=" + size() + ", identity=" + System.identityHashCode(this) + "]";
	}

}
