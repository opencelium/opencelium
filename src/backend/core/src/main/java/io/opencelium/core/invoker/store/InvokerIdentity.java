package io.opencelium.core.invoker.store;

import org.bson.Document;

/**
 * The invoker key and the invoker name of a stored invoker: the 2 fields that a read of a few fields gives, so that
 * the parts of the invoker, which can be large, stay in the database. The text of the value shows no invoker name,
 * because a log line can show it and a name can hold a value of the file.
 *
 * @param key  the invoker key
 * @param name the invoker name
 */
record InvokerIdentity(String key, String name) {

	/**
	 * @param fields a document that holds the fields {@value InvokerDocument#ID} and {@value InvokerDocument#NAME}, as
	 *               the read of these 2 fields of an invoker gives it
	 */
	static InvokerIdentity of(Document fields) {
		return new InvokerIdentity(fields.getString(InvokerDocument.ID), fields.getString(InvokerDocument.NAME));
	}

	@Override
	public String toString() {
		return "InvokerIdentity[key=" + key + "]";
	}

}
