package io.opencelium.core.icon.store;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Each operation goes through the tenant-document access, so an icon of another tenant looks like an icon that does not
 * exist.
 */
@Repository
class IconRepository {

	private final TenantDocuments documents;

	private final CurrentTenant currentTenant;

	IconRepository(TenantDocuments documents, CurrentTenant currentTenant) {
		this.documents = documents;
		this.currentTenant = currentTenant;
	}

	Optional<IconDocument> findById(String id) {
		return documents.findOne(IconDocument.class, where(IconDocument.ID).is(id));
	}

	/** The database gives only the ID and the fingerprint, so the PNG stays in the database. */
	Optional<String> findFingerprintById(String id) {
		return documents.findFields(IconDocument.class, where(IconDocument.ID).is(id), Sort.unsorted(),
				IconDocument.FINGERPRINT)
			.stream()
			.findFirst()
			.map(found -> found.getString(IconDocument.FINGERPRINT));
	}

	/**
	 * The database gives only the ID and the fingerprint of each icon, so the PNG files stay in the database.
	 *
	 * @return the fingerprints by document ID; an ID without an icon is not in the map
	 */
	Map<String, String> findFingerprintsByIds(Collection<String> ids) {
		Map<String, String> fingerprints = new HashMap<>();
		for (Document found : documents.findFields(IconDocument.class, where(IconDocument.ID).in(ids), Sort.unsorted(),
				IconDocument.FINGERPRINT)) {
			fingerprints.put(found.getString(IconDocument.ID), found.getString(IconDocument.FINGERPRINT));
		}
		return fingerprints;
	}

	/**
	 * The tenant-document access has no upsert, so the change is 1 update of the icon, or 1 insert when no icon
	 * matched. When another set inserted the icon in the meantime, the insert is refused and the update runs again. A
	 * delete between the 2 updates leaves no icon, as if the delete came after this set.
	 */
	void save(String id, byte[] png, String fingerprint) {
		if (replace(id, png, fingerprint) == 0) {
			try {
				documents.insert(new IconDocument(id, currentTenant.get().value(), png, fingerprint));
			}
			catch (DuplicateKeyException insertedInTheMeantime) {
				replace(id, png, fingerprint);
			}
		}
	}

	void deleteById(String id) {
		documents.delete(IconDocument.class, where(IconDocument.ID).is(id));
	}

	void deleteByIds(Collection<String> ids) {
		documents.delete(IconDocument.class, where(IconDocument.ID).in(ids));
	}

	private long replace(String id, byte[] png, String fingerprint) {
		return documents.update(IconDocument.class, where(IconDocument.ID).is(id),
				new Update().set(IconDocument.PNG, png).set(IconDocument.FINGERPRINT, fingerprint));
	}

}
