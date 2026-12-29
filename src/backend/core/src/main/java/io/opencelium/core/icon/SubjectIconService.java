package io.opencelium.core.icon;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** No method checks the access: the caller must do it first. */
public interface SubjectIconService {

	Optional<String> fingerprintOf(IconKind kind, String subjectId);

	Map<String, String> fingerprintsOf(IconKind kind, Collection<String> subjectIds);

	void delete(IconKind kind, String subjectId);

	void deleteAll(IconKind kind, Collection<String> subjectIds);

}
