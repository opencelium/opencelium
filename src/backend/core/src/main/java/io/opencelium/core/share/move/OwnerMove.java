package io.opencelium.core.share.move;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;

public final class OwnerMove {

	private static final int MAX_TRIES = 10;

	private final String noun;

	private final MovableResources resources;

	private final NumberedNames names;

	public OwnerMove(String noun, MovableResources resources, NumberedNames names) {
		this.noun = noun;
		this.resources = resources;
		this.names = names;
	}

	/**
	 * The free names move first, else a numbered name could take one of them. The ACL entries go last, so that the
	 * moved resources lose them too. A stopped call can run again: a moved resource does not match any more.
	 */
	public void move(String userId, String newOwnerId) {
		if (userId.equals(newOwnerId)) {
			throw new IllegalArgumentException("The new owner must not be the OpenCelium user whose resources move.");
		}
		Map<Boolean, List<NameRevision>> byNameInUse = resources.findNameRevisionsOfOwner(userId)
			.stream()
			.collect(Collectors.partitioningBy(resource -> resources.nameKeyInUse(newOwnerId, resource.nameKey())));
		for (NameRevision resource : byNameInUse.get(false)) {
			moveOne(resource, userId, newOwnerId);
		}
		for (NameRevision resource : byNameInUse.get(true)) {
			moveOne(resource, userId, newOwnerId);
		}
		resources.removeUserEntries(userId);
	}

	private void moveOne(NameRevision listed, String userId, String newOwnerId) {
		NameRevision resource = listed;
		for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
			if (tryMove(resource, userId, newOwnerId)) {
				return;
			}
			Optional<NameRevision> again = resources.findNameRevisionOfOwnerByKey(userId, resource.key());
			if (again.isEmpty()) {
				return;
			}
			resource = again.get();
		}
		throw new IllegalStateException("The " + noun + " " + listed.key() + " did not move to the new owner:"
				+ " other writes changed it or took its name in each of " + MAX_TRIES + " tries.");
	}

	private boolean tryMove(NameRevision resource, String userId, String newOwnerId) {
		try {
			if (!resources.nameKeyInUse(newOwnerId, resource.nameKey())) {
				return resources.moveToOwner(resource.key(), userId, newOwnerId);
			}
			String name = names.lowestFree(resource.name(), nameKey -> resources.nameKeyInUse(newOwnerId, nameKey));
			return resources.moveToOwnerWithName(resource.key(), userId, resource.revision(), newOwnerId, name,
					names.nameKeyOf(name));
		}
		catch (DuplicateKeyException duplicate) {
			return false;
		}
	}

}
