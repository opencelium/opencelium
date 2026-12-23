package io.opencelium.execution.path;

import java.util.LinkedHashMap;

/**
 * An object of a JSON body for a run, with its names in their order. It is a map in each other way, but its text form
 * holds no part of the body. Jayway writes a value of the body into the message of a failure, and the full body for each
 * argument of a function. The time of the text of a {@link LinkedHashMap} grows with its size and also with its levels,
 * and nothing can stop it. And a value of a body can be a credential.
 */
final class JsonObject extends LinkedHashMap<String, Object> {

	private static final long serialVersionUID = 1L;

	/** Most objects of a large body have few names, so the first table is smaller than the one of the superclass. */
	private static final int FIRST_CAPACITY = 4;

	JsonObject() {
		super(FIRST_CAPACITY);
	}

	/**
	 * The size and the identity: Jayway evaluates an argument of a function again only when the text of the document is
	 * another one.
	 */
	@Override
	public String toString() {
		return "JsonObject[size=" + size() + ", identity=" + System.identityHashCode(this) + "]";
	}

}
