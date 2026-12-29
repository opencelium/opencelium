package io.opencelium.core.settings;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

final class TenantSettingsRepository {

	private final TenantDocuments documents;

	TenantSettingsRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	Optional<Document> values(TenantId tenant) {
		return documents.findOne(TenantSettingsDocument.class, own(tenant)).map(TenantSettingsDocument::values);
	}

	Optional<Document> change(TenantId tenant, Map<String, Object> values, Collection<String> resets,
			Map<String, @Nullable Object> expected) {
		if (values.isEmpty() && resets.isEmpty()) {
			return Optional.empty();
		}
		Update update = new Update();
		values.forEach((key, value) -> update.set(TenantSettingsDocument.VALUES + "." + key, value));
		resets.forEach(key -> update.unset(TenantSettingsDocument.VALUES + "." + key));
		Criteria condition = own(tenant);
		expected.forEach((key, value) -> condition.and(TenantSettingsDocument.VALUES + "." + key).is(value));
		Optional<TenantSettingsDocument> before = replaced(condition, update);
		if (before.isEmpty() && !values.isEmpty()) {
			insertEmpty(tenant);
			before = replaced(condition, update);
			if (before.isEmpty()) {
				throw expected.isEmpty()
						? new IllegalStateException("The tenant settings of the tenant '" + tenant
								+ "' are not in the database: the change is not applied.")
						: new SettingsChangedException();
			}
		}
		return before.map(TenantSettingsDocument::values);
	}

	/** Gives the document that exactly this update replaced, because the settings service deletes its secrets. */
	private Optional<TenantSettingsDocument> replaced(Criteria condition, Update update) {
		return documents.findAndModify(TenantSettingsDocument.class, condition, update);
	}

	private void insertEmpty(TenantId tenant) {
		try {
			documents.insert(TenantSettingsDocument.empty(tenant));
		}
		catch (DuplicateKeyException alreadyMade) {
			// The document exists: the update that follows changes it, or finds that a list in it changed.
		}
	}

	private static Criteria own(TenantId tenant) {
		return where(TenantSettingsDocument.ID).is(tenant.value());
	}

}
