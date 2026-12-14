package io.opencelium.core.icon.store;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;

/**
 * The icons of the subjects for their features, on the stored icons of the current tenant.
 * <p>
 * This service uses only the repository of the icons. The icons service of the endpoint uses the access implementation
 * of each kind, and an access implementation uses the feature of its kind. That feature uses this service, so a use of
 * the icons service would make a cycle of beans, and core would not start.
 */
@Service
final class StoredSubjectIconService implements SubjectIconService {

	private final IconRepository icons;

	StoredSubjectIconService(IconRepository icons) {
		this.icons = icons;
	}

	@Override
	public Optional<String> fingerprintOf(IconKind kind, String subjectId) {
		return icons.findFingerprintById(IconDocument.idOf(kind, subjectId));
	}

	@Override
	public Map<String, String> fingerprintsOf(IconKind kind, Collection<String> subjectIds) {
		Map<String, String> subjectByDocumentId = subjectsByDocumentId(kind, subjectIds);
		Map<String, String> fingerprints = new HashMap<>();
		icons.findFingerprintsByIds(subjectByDocumentId.keySet())
			.forEach((documentId, fingerprint) -> fingerprints.put(subjectByDocumentId.get(documentId), fingerprint));
		return fingerprints;
	}

	@Override
	public void delete(IconKind kind, String subjectId) {
		icons.deleteById(IconDocument.idOf(kind, subjectId));
	}

	@Override
	public void deleteAll(IconKind kind, Collection<String> subjectIds) {
		icons.deleteByIds(subjectsByDocumentId(kind, subjectIds).keySet());
	}

	/** The subject ID for each icon document ID of the subjects, so that a result of the repository maps back. */
	private static Map<String, String> subjectsByDocumentId(IconKind kind, Collection<String> subjectIds) {
		Map<String, String> subjectByDocumentId = new HashMap<>();
		for (String subjectId : subjectIds) {
			subjectByDocumentId.put(IconDocument.idOf(kind, subjectId), subjectId);
		}
		return subjectByDocumentId;
	}

}
