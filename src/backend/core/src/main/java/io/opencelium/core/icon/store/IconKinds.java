package io.opencelium.core.icon.store;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;

/**
 * The fixed list of the kinds of subject, each with its access implementation. The endpoint selects the access of a
 * kind here, by the name of the kind in the path of the request. A kind without an access implementation, or with
 * more than 1, stops the start, because a request for that kind could then not tell which access rule applies.
 */
@Component
final class IconKinds {

	private final Map<IconKind, IconAccess> accesses = new EnumMap<>(IconKind.class);

	/**
	 * @param accesses the access implementations that the features of the kinds give
	 * @throws IllegalStateException when a kind has no access implementation or more than 1; the message names the
	 *                               kind
	 */
	IconKinds(List<IconAccess> accesses) {
		for (IconAccess access : accesses) {
			IconAccess other = this.accesses.putIfAbsent(access.kind(), access);
			if (other != null) {
				throw new IllegalStateException("The kind " + access.kind().pathSegment()
						+ " has more than 1 icon access implementation: " + other.getClass().getName() + " and "
						+ access.getClass().getName() + ".");
			}
		}
		for (IconKind kind : IconKind.values()) {
			if (!this.accesses.containsKey(kind)) {
				throw new IllegalStateException("The kind " + kind.pathSegment() + " has no icon access implementation.");
			}
		}
	}

	/**
	 * @param pathSegment the name of the kind in the path of the request, for example {@code users}
	 * @return the access implementation of the kind; nothing for a name that is no kind
	 */
	Optional<IconAccess> accessOf(String pathSegment) {
		for (IconKind kind : IconKind.values()) {
			if (kind.pathSegment().equals(pathSegment)) {
				return Optional.of(accesses.get(kind));
			}
		}
		return Optional.empty();
	}

}
