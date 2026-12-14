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
 * The icons collection, limited to the icons of the current tenant: each operation goes through the tenant-document
 * access, so an icon of another tenant looks like an icon that does not exist.
 */
@Repository
class IconRepository {

	private final TenantDocuments documents;

	private final CurrentTenant currentTenant;

	IconRepository(TenantDocuments documents, CurrentTenant currentTenant) {
		this.documents = documents;
		this.currentTenant = currentTenant;
	}

	/** The icon with this document ID. */
	Optional<IconDocument> findById(String id) {
		return documents.findOne(IconDocument.class, where(IconDocument.ID).is(id));
	}

	/**
	 * The fingerprint of the icon with this document ID. The database gives only the ID and the fingerprint, so the PNG
	 * stays in the database.
	 */
	Optional<String> findFingerprintById(String id) {
		return documents.findFields(IconDocument.class, where(IconDocument.ID).is(id), Sort.unsorted(),
				IconDocument.FINGERPRINT)
			.stream()
			.findFirst()
			.map(found -> found.getString(IconDocument.FINGERPRINT));
	}

	/**
	 * The fingerprint of each icon whose document ID is in the collection, by document ID. The database gives only the
	 * ID and the fingerprint of each icon, so the PNG files stay in the database. An ID without an icon is no key of
	 * the map.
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
	 * Keeps the PNG and its fingerprint as the icon with this document ID, and replaces an icon that exists. The
	 * tenant-document access has no upsert, so the change is 1 update of the icon, or 1 insert when no icon matched.
	 * When another set inserted the icon in the meantime, the insert is refused and the update runs again. A delete
	 * between the 2 updates leaves no icon, as if the delete came after this set.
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

	/** Deletes the icon with this document ID; nothing happens when no icon has it. */
	void deleteById(String id) {
		documents.delete(IconDocument.class, where(IconDocument.ID).is(id));
	}

	/** Deletes each icon whose document ID is in the collection; an ID without an icon is no error. */
	void deleteByIds(Collection<String> ids) {
		documents.delete(IconDocument.class, where(IconDocument.ID).in(ids));
	}

	private long replace(String id, byte[] png, String fingerprint) {
		return documents.update(IconDocument.class, where(IconDocument.ID).is(id),
				new Update().set(IconDocument.PNG, png).set(IconDocument.FINGERPRINT, fingerprint));
	}

}
