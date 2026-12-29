package io.opencelium.execution.path;

import java.util.LinkedHashMap;

final class JsonObject extends LinkedHashMap<String, Object> {

	private static final long serialVersionUID = 1L;

	private static final int FIRST_CAPACITY = 4;

	JsonObject() {
		super(FIRST_CAPACITY);
	}

	/**
	 * Without a value, which can be a credential: Jayway writes it into the message of a failure. With the identity:
	 * Jayway keeps the old value of an argument of a function while the text of the document is the same.
	 */
	@Override
	public String toString() {
		return "JsonObject[size=" + size() + ", identity=" + System.identityHashCode(this) + "]";
	}

}
