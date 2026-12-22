package io.opencelium.core.tenant.json;

/**
 * Changes a JSON value into its stored form in a tenant document, and back. A JSON value is a {@link String}, a
 * {@link Number}, a {@link Boolean}, {@code null}, a {@link java.util.Map} for a JSON object or a
 * {@link java.util.List} for a JSON array, at each depth.
 * <p>
 * The stored form has only types that the database keeps. The database and its client give some keys a meaning, so a
 * key that is empty, that is {@code _class}, or that starts with {@code $} or {@code %} gets 1 more {@code %} at its
 * start. The way back removes it, so each key and each value come back as they were.
 */
public final class StoredJson {

	private StoredJson() {
	}

	/**
	 * @param value a JSON value that the database can keep; {@code null} for a JSON {@code null}
	 * @return the value for a field of a tenant document
	 */
	public static Object toStored(Object value) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param stored the value of a field of a tenant document, in the form of {@link #toStored}
	 * @return the JSON value; {@code null} for a JSON {@code null}
	 */
	public static Object fromStored(Object stored) {
		throw new UnsupportedOperationException();
	}

}
