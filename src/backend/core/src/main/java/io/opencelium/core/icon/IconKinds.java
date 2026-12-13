package io.opencelium.core.icon;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * The fixed list of the kinds of subject, each with its access implementation. The endpoint selects the access of a
 * kind here, by the name of the kind in the path of the request. A kind without an access implementation, or with
 * more than 1, stops the start, because a request for that kind could then not tell which access rule applies.
 */
@Component
final class IconKinds {

	private final List<IconAccess> accesses;

	/**
	 * @param accesses the access implementations that the features of the kinds give
	 * @throws IllegalStateException when a kind has no access implementation or more than 1; the message names the
	 *                               kind
	 */
	IconKinds(List<IconAccess> accesses) {
		this.accesses = accesses;
	}

	/**
	 * @param pathSegment the name of the kind in the path of the request, for example {@code users}
	 * @return the access implementation of the kind; nothing for a name that is no kind
	 */
	Optional<IconAccess> accessOf(String pathSegment) {
		throw new UnsupportedOperationException();
	}

}
