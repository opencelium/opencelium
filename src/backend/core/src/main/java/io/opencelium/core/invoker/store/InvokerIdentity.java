package io.opencelium.core.invoker.store;

import org.bson.Document;

record InvokerIdentity(String key, String name) {

	static InvokerIdentity of(Document fields) {
		return new InvokerIdentity(fields.getString(InvokerDocument.ID), fields.getString(InvokerDocument.NAME));
	}

	/** Without the name: a log line can show this text, and a name can hold a value of the file. */
	@Override
	public String toString() {
		return "InvokerIdentity[key=" + key + "]";
	}

}
