package io.opencelium.core.share.move;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;

/**
 * Gives the resources of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the resources of the current tenant.
 * <p>
 * Each resource moves with 1 conditional update on its key and its old owner, so a resource that moved does not match
 * again, and a second call with the same 2 user IDs moves only the resources that a stopped call left.
 * <p>
 * The names of 1 owner are unique, not case-sensitive, so a moved resource whose name the new owner uses already gets a
 * numbered name. A new name is a change of the content, so it adds 1 to the revision number. That update also has the
 * condition on the revision number that the move read, so that the numbered form of an old name never replaces a name
 * that a change wrote in between. The unique index of the owner refuses a name that another write took after the
 * lookup; the move then reads the resource again and tries again.
 * <p>
 * The resources whose name the new owner does not use move first, so that each of them keeps its name and its revision
 * number, also when another moved resource would get a numbered name that is the same as its name. For example, when
 * the new owner has {@code GitHub}, the moved resource {@code GitHub_2} keeps its name, and the moved resource
 * {@code GitHub} gets {@code GitHub_3}. Each try examines the name again, so a resource whose name another write took
 * in the meantime still gets a numbered name.
 * <p>
 * The removal of the ACL entries comes after the moves, so that it also reaches the moved resources and an entry that
 * another request wrote while the resources moved.
 */
public final class OwnerMove {

	private static final int MAX_TRIES = 10;

	private final String noun;

	private final MovableResources resources;

	private final NumberedNames names;

	/**
	 * @param noun the word for a resource of the feature in the message of a failed move, for example {@code invoker}
	 */
	public OwnerMove(String noun, MovableResources resources, NumberedNames names) {
		this.noun = noun;
		this.resources = resources;
		this.names = names;
	}

	/**
	 * @throws IllegalArgumentException when the 2 user IDs are the same: a move to the old owner would give each
	 *                                  resource a numbered name, because the old owner has each name
	 * @throws IllegalStateException    when other writes stop the move of 1 resource in {@value #MAX_TRIES} tries; the
	 *                                  resources that moved before it stay with the new owner, and a second call
	 *                                  continues the move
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

	/**
	 * A resource that the old owner does not own any more needs no further try: a parallel call moved it, or a delete
	 * removed it.
	 */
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
