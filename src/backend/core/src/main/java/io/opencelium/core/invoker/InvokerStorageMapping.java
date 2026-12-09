package io.opencelium.core.invoker;

import org.bson.Document;

import io.opencelium.common.invoker.Invoker;

/**
 * The stored form of an invoker model: the parts of the invoker as 1 document, and the model again from that document.
 * The fields of the document have the names of the JSON form, and each default value is kept as its text, so that a
 * decimal keeps each digit and its scale, also beyond the 34 digits of a BSON decimal. The document holds only texts,
 * whole numbers, flags, lists and documents, and no Java class name, so that a rename of a class of the model does not
 * break a stored invoker. A flag with the value {@code false} and an empty list stay apart from a part that the model
 * does not have.
 */
final class InvokerStorageMapping {

	private InvokerStorageMapping() {
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @return the document of the parts of the invoker
	 */
	static Document toDocument(Invoker invoker) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @param document a document that {@link #toDocument(Invoker)} gave, as the database gives it back
	 * @return the invoker model of the document
	 */
	static Invoker toInvoker(Document document) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
