package io.opencelium.core.settings;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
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
		return find(tenant).map(TenantSettingsDocument::values);
	}

	Optional<Document> change(TenantId tenant, Map<String, Object> values, Collection<String> resets) {
		if (values.isEmpty() && resets.isEmpty()) {
			return Optional.empty();
		}
		Optional<TenantSettingsDocument> before = find(tenant);
		if (before.isEmpty()) {
			if (values.isEmpty()) {
				return Optional.empty();
			}
			insertEmpty(tenant);
		}
		Update update = new Update();
		values.forEach((key, value) -> update.set(TenantSettingsDocument.VALUES + "." + key, value));
		resets.forEach(key -> update.unset(TenantSettingsDocument.VALUES + "." + key));
		if (documents.update(TenantSettingsDocument.class, own(tenant), update) == 0) {
			throw new IllegalStateException("The tenant settings of the tenant '" + tenant
					+ "' are not in the database: the change is not applied.");
		}
		return before.map(TenantSettingsDocument::values);
	}

	private Optional<TenantSettingsDocument> find(TenantId tenant) {
		return documents.findOne(TenantSettingsDocument.class, own(tenant));
	}

	private void insertEmpty(TenantId tenant) {
		try {
			documents.insert(TenantSettingsDocument.empty(tenant));
		}
		catch (DuplicateKeyException alreadyMade) {
			// A parallel change made the document first, and the update that follows changes it.
		}
	}

	private static Criteria own(TenantId tenant) {
		return where(TenantSettingsDocument.ID).is(tenant.value());
	}

}
