package io.opencelium.core.settings;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import com.mongodb.ReadPreference;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

final class SettingsRepository {

	static final String COLLECTION = "settings";

	static final String INSTALLATION_ID = "installation";

	private final MongoTemplate mongo;

	SettingsRepository(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	/**
	 * From the primary, also with another read preference in the MongoDB URI: members that are apart can give an old
	 * secret reference around a new address, and then the old password goes to the new host.
	 */
	Optional<Document> installationValues() {
		Query installation = Query.query(Criteria.where("_id").is(INSTALLATION_ID))
				.withReadPreference(ReadPreference.primary());
		return Optional.ofNullable(mongo.findOne(installation, Document.class, COLLECTION));
	}

	/**
	 * The result is the document that exactly this update replaced, because the settings service deletes the secrets
	 * that the update took out.
	 */
	Optional<Document> change(Map<String, Object> values, Collection<String> resets,
			Map<String, @Nullable Object> expected) {
		if (values.isEmpty() && resets.isEmpty()) {
			return Optional.empty();
		}
		Update update = new Update();
		values.forEach(update::set);
		resets.forEach(update::unset);
		Criteria installation = Criteria.where("_id").is(INSTALLATION_ID);
		expected.forEach((key, value) -> {
			Criteria field = installation.and(key);
			// An upsert writes each field of an equality condition into a new document, also a null.
			if (value == null) {
				field.exists(false);
			}
			else {
				field.is(value);
			}
		});
		try {
			// Without the upsert, a reset whose expected values a parallel change replaced would look like a success.
			return replaced(installation, update, !values.isEmpty() || !expected.isEmpty());
		}
		catch (DuplicateKeyException ex) {
			// The document exists now: a parallel change made it, or a value in it is not the expected one.
			return Optional.of(replaced(installation, update, false).orElseThrow(SettingsChangedException::new));
		}
	}

	private Optional<Document> replaced(Criteria installation, Update update, boolean upsert) {
		FindAndModifyOptions before = FindAndModifyOptions.options().returnNew(false).upsert(upsert);
		return Optional.ofNullable(
				mongo.findAndModify(Query.query(installation), update, before, Document.class, COLLECTION));
	}

}
