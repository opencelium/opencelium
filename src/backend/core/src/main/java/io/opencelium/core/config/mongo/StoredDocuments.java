package io.opencelium.core.config.mongo;

import org.bson.Document;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.convert.MongoConverter;

/**
 * Makes the objects of stored documents, so that a damaged document puts no stored value into an exception. The
 * exceptions of Spring Data quote the values of a document that lacks fields or has fields of the wrong type, for
 * example a password hash or a ciphertext, and an exception that reaches a log would write them there.
 * <p>
 * This class makes no query: the caller reads the document in its own way, so that the tenant-document access stays the
 * only way to the documents of a tenant.
 */
public final class StoredDocuments {

	private StoredDocuments() {
	}

	/**
	 * Makes the object of a document that the database gave. Nothing but the form of the stored document can stop this
	 * step, so each exception of it means a damaged document.
	 *
	 * @throws MappingException when the document lacks fields or has fields of the wrong type; it names only the type
	 *                          and the kind of the failure, and it has no cause
	 */
	public static <T> T read(MongoConverter converter, Class<T> type, Document document) {
		try {
			return converter.read(type, document);
		}
		catch (RuntimeException failure) {
			// Not the text or the cause: they can quote each value of the document, for example a password hash.
			throw new MappingException("A stored " + type.getSimpleName() + " is damaged: it lacks fields or has"
					+ " fields of the wrong type (" + failure.getClass().getSimpleName() + ").");
		}
	}

}
