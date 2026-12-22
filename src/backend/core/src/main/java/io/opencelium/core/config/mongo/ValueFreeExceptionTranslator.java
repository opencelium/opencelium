package io.opencelium.core.config.mongo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mongodb.MongoCommandException;
import com.mongodb.MongoCursorNotFoundException;
import com.mongodb.MongoWriteException;
import com.mongodb.WriteError;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoExceptionTranslator;

/**
 * Translates the exceptions of the MongoDB driver as Spring Data does, but without the text of the server. That text
 * can quote stored values, for example a username, an email or an LDAP DN, and an exception that reaches a log would
 * write them there.
 * <ul>
 * <li>A duplicate-key error names only the collection and the index, and it has no cause, because the cause holds the
 * server's text.</li>
 * <li>Each other operation that the server refuses keeps its type, the error number and, when the server gives one, the
 * name of the error. Its cause is a copy of the driver's exception without the server's text. No list of error numbers
 * selects the refusals: the server decides which text quotes a value.</li>
 * </ul>
 * A refused bulk write is not covered and keeps the server's text: core makes no bulk write. The first one needs a case
 * here.
 */
final class ValueFreeExceptionTranslator extends MongoExceptionTranslator {

	/** The collection and the index in the server's text, for example {@code collection: db.users index: email_1}. */
	private static final Pattern COLLECTION_AND_INDEX = Pattern.compile("collection: (\\S+) index: (\\S+)");

	/** Takes the place of the server's text. */
	private static final String TEXT_LEFT_OUT = "(text left out: it can quote stored values)";

	@Override
	public DataAccessException translateExceptionIfPossible(RuntimeException ex) {
		DataAccessException translated = super.translateExceptionIfPossible(ex);
		if (translated instanceof DuplicateKeyException) {
			return withCollectionAndIndex(ex);
		}
		return switch (ex) {
			case MongoWriteException refused -> super.translateExceptionIfPossible(withoutText(refused));
			case MongoCommandException refused -> super.translateExceptionIfPossible(withoutText(refused));
			default -> translated;
		};
	}

	private static DuplicateKeyException withCollectionAndIndex(RuntimeException ex) {
		Matcher where = COLLECTION_AND_INDEX.matcher(String.valueOf(ex.getMessage()));
		return new DuplicateKeyException(where.find()
				? "Duplicate key in the collection " + where.group(1) + " on the index " + where.group(2)
				: "Duplicate key");
	}

	private static MongoWriteException withoutText(MongoWriteException refused) {
		return new MongoWriteException(new WriteError(refused.getCode(), TEXT_LEFT_OUT, new BsonDocument()),
				refused.getServerAddress(), refused.getErrorLabels());
	}

	/**
	 * The driver makes the text of this exception from the reply of the server, so the copy gets a reply of its own.
	 * Spring Data knows the exception of a cursor that the server does not have any more by its class and each other
	 * one by its error number, so only that copy needs the class of the original.
	 */
	private static MongoCommandException withoutText(MongoCommandException refused) {
		var reply = new BsonDocument("ok", new BsonInt32(0)).append("code", new BsonInt32(refused.getErrorCode()))
				.append("codeName", new BsonString(refused.getErrorCodeName()))
				.append("errmsg", new BsonString(TEXT_LEFT_OUT));
		MongoCommandException copy = refused instanceof MongoCursorNotFoundException gone
				? new MongoCursorNotFoundException(gone.getCursorId(), reply, gone.getServerAddress())
				: new MongoCommandException(reply, refused.getServerAddress());
		refused.getErrorLabels().forEach(copy::addLabel);
		return copy;
	}

}
