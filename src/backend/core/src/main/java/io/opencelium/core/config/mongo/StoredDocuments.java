package io.opencelium.core.config.mongo;

import org.bson.Document;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.convert.MongoConverter;

public final class StoredDocuments {

	private StoredDocuments() {
	}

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
