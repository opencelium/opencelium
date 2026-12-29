package io.opencelium.core.settings;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Not behind the tenant-document access, because the settings of the installation belong to no tenant. */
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
	Optional<Document> change(Map<String, Object> values, Collection<String> resets) {
		if (values.isEmpty() && resets.isEmpty()) {
			return Optional.empty();
		}
		Update update = new Update();
		values.forEach(update::set);
		resets.forEach(update::unset);
		Query installation = Query.query(Criteria.where("_id").is(INSTALLATION_ID));
		FindAndModifyOptions before = FindAndModifyOptions.options().returnNew(false).upsert(!values.isEmpty());
		return Optional.ofNullable(mongo.findAndModify(installation, update, before, Document.class, COLLECTION));
	}

}
