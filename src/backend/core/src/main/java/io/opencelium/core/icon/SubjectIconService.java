package io.opencelium.core.icon;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * The icons of the subjects of the current tenant, for the features of the subjects. No operation examines the access:
 * the caller must do it first. No operation reads a PNG. A feature deletes its subjects first and their icons after
 * that.
 */
public interface SubjectIconService {

	Optional<String> fingerprintOf(IconKind kind, String subjectId);

	/** @return the fingerprints by subject ID; a subject without an icon is not in the map */
	Map<String, String> fingerprintsOf(IconKind kind, Collection<String> subjectIds);

	/** A subject without an icon is no error. */
	void delete(IconKind kind, String subjectId);

	/** A subject without an icon is no error. */
	void deleteAll(IconKind kind, Collection<String> subjectIds);

}
