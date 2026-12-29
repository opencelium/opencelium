package io.opencelium.core.settings;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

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

	Optional<Document> installationValues() {
		return Optional.ofNullable(mongo.findById(INSTALLATION_ID, Document.class, COLLECTION));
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
		expected.forEach((key, value) -> installation.and(key).is(value));
		try {
			return replaced(installation, update, !values.isEmpty());
		}
		catch (DuplicateKeyException ex) {
			// The document exists now: a parallel change made it, or a list in it is not the expected one.
			return Optional.of(replaced(installation, update, false).orElseThrow(SettingsChangedException::new));
		}
	}

	private Optional<Document> replaced(Criteria installation, Update update, boolean upsert) {
		FindAndModifyOptions before = FindAndModifyOptions.options().returnNew(false).upsert(upsert);
		return Optional.ofNullable(
				mongo.findAndModify(Query.query(installation), update, before, Document.class, COLLECTION));
	}

}
