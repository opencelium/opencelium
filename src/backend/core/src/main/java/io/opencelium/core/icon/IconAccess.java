package io.opencelium.core.icon;

import java.util.Optional;

public interface IconAccess {

	IconKind kind();

	/**
	 * Empty for an unknown subject and for no access: the endpoint must not tell the 2 cases apart. The {@code id} is
	 * the text of the request, for example {@code me}, and can differ from the result.
	 */
	Optional<String> subjectOf(String userId, String id, IconOperation operation);

}
