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

/**
 * The database values of the tenant settings of the current tenant: 1 tenant document of the collection
 * {@code tenant_settings} for each tenant, with a value for each tenant setting that is different from its default.
 * The document ID is the tenant ID, so a read finds the document by its ID. A tenant without a document has the
 * defaults. Only the settings service reads and writes it, and each operation goes through the tenant-document
 * access, so it never reaches the document of another tenant.
 */
final class TenantSettingsRepository {

	private final TenantDocuments documents;

	/** @param documents the tenant-document access, the only path to the documents of the current tenant */
	TenantSettingsRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	/**
	 * The database values of the tenant.
	 *
	 * @param tenant the current tenant
	 * @return the values by setting key as the database keeps them, or empty when the tenant has no database value
	 */
	Optional<Document> values(TenantId tenant) {
		return find(tenant).map(TenantSettingsDocument::values);
	}

	/**
	 * Changes the values of the tenant in 1 update of its document, so a change applies all its values or none. A
	 * setting key is the path of its field: {@code team.colour} is the field {@code colour} of the subdocument
	 * {@code team}. The first change of a tenant makes its document before the update, and a document without a value
	 * has the same meaning as no document.
	 *
	 * @param tenant the current tenant
	 * @param values the setting keys and their new database values
	 * @param resets the setting keys whose database value the update removes
	 * @return the values as they were before the update, or empty when the tenant had none or nothing changed
	 */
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

	/**
	 * Makes the document of the tenant without a value. A change of another core instance can make it first: its
	 * document is then the one that the update changes.
	 */
	private void insertEmpty(TenantId tenant) {
		try {
			documents.insert(TenantSettingsDocument.empty(tenant));
		}
		catch (DuplicateKeyException alreadyMade) {
			// The document of the tenant exists, and the update that follows changes it.
		}
	}

	private static Criteria own(TenantId tenant) {
		return where(TenantSettingsDocument.ID).is(tenant.value());
	}

}
