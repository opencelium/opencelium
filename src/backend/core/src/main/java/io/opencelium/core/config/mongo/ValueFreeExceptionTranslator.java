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
 * The text of the server can quote stored values at each error number, for example a username or an LDAP DN, and an
 * exception can reach a log: so no list of error numbers here. A refused bulk write is not covered: core makes none,
 * and the first one needs a case here.
 */
final class ValueFreeExceptionTranslator extends MongoExceptionTranslator {

	private static final Pattern COLLECTION_AND_INDEX = Pattern.compile("collection: (\\S+) index: (\\S+)");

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

	/** Spring Data knows the exception of a missing cursor by its class, and each other one by its error number. */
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
