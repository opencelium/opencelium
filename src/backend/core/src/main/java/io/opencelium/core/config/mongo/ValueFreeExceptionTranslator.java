package io.opencelium.core.config.mongo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoExceptionTranslator;

/**
 * Translates the exceptions of the MongoDB driver as Spring Data does, but gives a duplicate-key error without the
 * stored values. The server's text of a duplicate-key error quotes the values of the unique index, for example a
 * username, an email or an LDAP DN, and an exception that reaches a log would write them there. The translated
 * exception names only the collection and the index, and it has no cause, because the cause holds the server's text.
 */
final class ValueFreeExceptionTranslator extends MongoExceptionTranslator {

	/** The collection and the index in the server's text, for example {@code collection: db.users index: email_1}. */
	private static final Pattern COLLECTION_AND_INDEX = Pattern.compile("collection: (\\S+) index: (\\S+)");

	@Override
	public DataAccessException translateExceptionIfPossible(RuntimeException ex) {
		DataAccessException translated = super.translateExceptionIfPossible(ex);
		if (!(translated instanceof DuplicateKeyException)) {
			return translated;
		}
		Matcher where = COLLECTION_AND_INDEX.matcher(String.valueOf(ex.getMessage()));
		return new DuplicateKeyException(where.find()
				? "Duplicate key in the collection " + where.group(1) + " on the index " + where.group(2)
				: "Duplicate key");
	}

}
