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

	Optional<String> findFingerprintById(String id) {
		return documents.findFields(IconDocument.class, where(IconDocument.ID).is(id), Sort.unsorted(),
				IconDocument.FINGERPRINT)
			.stream()
			.findFirst()
			.map(found -> found.getString(IconDocument.FINGERPRINT));
	}

	Map<String, String> findFingerprintsByIds(Collection<String> ids) {
		Map<String, String> fingerprints = new HashMap<>();
		for (Document found : documents.findFields(IconDocument.class, where(IconDocument.ID).in(ids), Sort.unsorted(),
				IconDocument.FINGERPRINT)) {
			fingerprints.put(found.getString(IconDocument.ID), found.getString(IconDocument.FINGERPRINT));
		}
		return fingerprints;
	}

	/**
	 * When another set inserts the icon after the first update, the insert is refused and the update runs again. A
	 * delete between the 2 updates wins.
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
