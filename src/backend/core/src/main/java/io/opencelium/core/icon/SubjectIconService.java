package io.opencelium.core.icon;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * The icons of the subjects of the current tenant for the features of the subjects: the read of the fingerprint of the
 * icon of 1 subject or of a list of subjects, which a feature shows in its own responses, and the delete of the icon of
 * 1 subject or of a list, after the feature deleted the subjects. No operation asks an access rule: the caller examined
 * the access of its OpenCelium user to the subjects. No operation reads a PNG.
 */
public interface SubjectIconService {

	/**
	 * @param kind      the kind of the subject
	 * @param subjectId the ID of the subject in its own feature
	 * @return the fingerprint of the icon of the subject; nothing when the subject has no icon
	 */
	Optional<String> fingerprintOf(IconKind kind, String subjectId);

	/**
	 * @param kind       the kind of the subjects
	 * @param subjectIds the IDs of the subjects in their own feature
	 * @return the fingerprint of the icon of each subject with an icon, by the ID of the subject; a subject without an
	 *         icon is no key of the map
	 */
	Map<String, String> fingerprintsOf(IconKind kind, Collection<String> subjectIds);

	/**
	 * Deletes the icon of the subject. A subject without an icon is no error.
	 *
	 * @param kind      the kind of the subject
	 * @param subjectId the ID of the subject in its own feature
	 */
	void delete(IconKind kind, String subjectId);

	/**
	 * Deletes the icon of each subject of the list. A subject without an icon is no error.
	 *
	 * @param kind       the kind of the subjects
	 * @param subjectIds the IDs of the subjects in their own feature
	 */
	void deleteAll(IconKind kind, Collection<String> subjectIds);

}
