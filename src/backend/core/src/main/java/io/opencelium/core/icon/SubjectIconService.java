package io.opencelium.core.icon;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

/**
 * The icons of the subjects of the current tenant for the features of the subjects: the read of the fingerprint of the
 * icon of 1 subject or of a list of subjects, which a feature shows in its own responses, and the delete of the icon of
 * 1 subject or of a list, after the feature deleted the subjects. No operation asks an access rule: the caller examined
 * the access of its OpenCelium user to the subjects. No operation reads a PNG.
 * <p>
 * This service uses only the repository of the icons. The icons service of the endpoint uses the access implementation
 * of each kind, and an access implementation uses the feature of its kind. That feature uses this service, so a use of
 * the icons service would make a cycle of beans, and core would not start.
 */
@Service
public final class SubjectIconService {

	private final IconRepository icons;

	SubjectIconService(IconRepository icons) {
		this.icons = icons;
	}

	/**
	 * @param kind      the kind of the subject
	 * @param subjectId the ID of the subject in its own feature
	 * @return the fingerprint of the icon of the subject; nothing when the subject has no icon
	 */
	public Optional<String> fingerprintOf(IconKind kind, String subjectId) {
		return icons.findFingerprintById(IconDocument.idOf(kind, subjectId));
	}

	/**
	 * @param kind       the kind of the subjects
	 * @param subjectIds the IDs of the subjects in their own feature
	 * @return the fingerprint of the icon of each subject with an icon, by the ID of the subject; a subject without an
	 *         icon is no key of the map
	 */
	public Map<String, String> fingerprintsOf(IconKind kind, Collection<String> subjectIds) {
		Map<String, String> subjectByDocumentId = subjectsByDocumentId(kind, subjectIds);
		Map<String, String> fingerprints = new HashMap<>();
		icons.findFingerprintsByIds(subjectByDocumentId.keySet())
			.forEach((documentId, fingerprint) -> fingerprints.put(subjectByDocumentId.get(documentId), fingerprint));
		return fingerprints;
	}

	/**
	 * Deletes the icon of the subject. A subject without an icon is no error.
	 *
	 * @param kind      the kind of the subject
	 * @param subjectId the ID of the subject in its own feature
	 */
	public void delete(IconKind kind, String subjectId) {
		icons.deleteById(IconDocument.idOf(kind, subjectId));
	}

	/**
	 * Deletes the icon of each subject of the list. A subject without an icon is no error.
	 *
	 * @param kind       the kind of the subjects
	 * @param subjectIds the IDs of the subjects in their own feature
	 */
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
