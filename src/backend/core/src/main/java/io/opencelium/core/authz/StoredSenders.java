package io.opencelium.core.authz;

import java.util.Optional;

public interface StoredSenders {

	/** Must be empty also while a delete of the OpenCelium user is running or stopped. */
	Optional<StoredSender> find(String userId);

}
