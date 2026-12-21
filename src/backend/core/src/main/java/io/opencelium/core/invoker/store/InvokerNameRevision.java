package io.opencelium.core.invoker.store;

import org.bson.Document;

/**
 * The invoker key, the invoker name, the name key and the revision number of a stored invoker: the fields that the
 * move to a new owner reads, so that the parts of the invoker stay in the database. The text of the value shows no
 * invoker name, because a log line can show it and a name can hold a value of the file.
 *
 * @param key      the invoker key
 * @param name     the invoker name
 * @param nameKey  the stored name key, which the unique index of the owner compares
 * @param revision the revision number of the stored invoker
 */
record InvokerNameRevision(String key, String name, String nameKey, long revision) {

	/** @return the names of the stored fields that {@link #of} reads, without the invoker key, which each read gives */
	static String[] fields() {
		return new String[] { InvokerDocument.NAME, InvokerDocument.NAME_KEY, InvokerDocument.REVISION };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back, and the invoker
	 *               key
	 */
	static InvokerNameRevision of(Document fields) {
		return new InvokerNameRevision(fields.getString(InvokerDocument.ID), fields.getString(InvokerDocument.NAME),
				fields.getString(InvokerDocument.NAME_KEY),
				fields.get(InvokerDocument.REVISION, Number.class).longValue());
	}

	@Override
	public String toString() {
		return "InvokerNameRevision[key=" + key + ", revision=" + revision + "]";
	}

}
