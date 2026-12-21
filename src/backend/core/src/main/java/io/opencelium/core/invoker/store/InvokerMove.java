package io.opencelium.core.invoker.store;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.core.user.OwnedResources;

/**
 * Gives the invokers of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the invokers of the current tenant.
 * <p>
 * Each invoker moves with 1 conditional update on its invoker key and its old owner, so an invoker that moved does not
 * match again, and a second call with the same 2 user IDs moves only the invokers that a stopped call left. The update
 * removes the ACL entry for the new owner, because the owner has the access level {@code admin} without an entry. The
 * move keeps the parts, the other ACL entries and the revision number. The icon of an invoker belongs to its invoker
 * key, so it stays with the invoker.
 * <p>
 * The invoker names of 1 owner are unique, not case-sensitive. When the new owner has an invoker with the name key of a
 * moved invoker, the moved invoker gets the name with {@code _} and the lowest free number, in the document and in its
 * parts, as an upload gives it. A new name is a change of the content, so it adds 1 to the revision number. That update
 * also has the condition on the revision number that the move read, so that the numbered form of an old name never
 * replaces a name that a change wrote in between. The unique index of the owner refuses a name that another write took
 * after the lookup; the move then reads the invoker again and tries again, up to {@value #MAX_TRIES} tries.
 * <p>
 * Before the first write, the move puts the invokers into 2 groups: the invokers whose name key the new owner does not
 * have at the start of the call, and the others. The first group moves first, so that each of its invokers keeps its
 * name and its revision number, also when an invoker of the second group would get a numbered name that is the same as
 * its name. For example, when the new owner has {@code GitHub}, the moved invoker {@code GitHub_2} keeps its name, and
 * the moved invoker {@code GitHub} gets {@code GitHub_3}. In each group the invokers move in the order of their name
 * keys. Each try examines the name of its invoker again, so an invoker of the first group whose name another write took
 * in the meantime still gets a numbered name.
 * <p>
 * The removal of the ACL entries for the deleted OpenCelium user comes after the moves, in 1 update for the whole
 * tenant, so that it also reaches the moved invokers and an entry that another request wrote while the invokers moved.
 * It keeps the entry for each OpenCelium user, the entries of other OpenCelium users and each revision number. It can
 * run again without an effect, so the whole call can run again in this order.
 * <p>
 * No read and no write has a condition of the access control: only the delete of an OpenCelium user calls this, and
 * its sender passes the rule "tenant admin", which gives the access level {@code admin} on each invoker of the current
 * tenant. The tenant limit of the tenant-document access applies to each of them.
 */
@Service
final class InvokerMove implements OwnedResources {

	/**
	 * The tries for 1 invoker: each update that matches nothing, because another write changed or moved the invoker,
	 * and each update that meets a name that another write took, counts.
	 */
	private static final int MAX_TRIES = 10;

	private final InvokerRepository invokers;

	/** @param invokers the invokers of the current tenant */
	InvokerMove(InvokerRepository invokers) {
		this.invokers = invokers;
	}

	/**
	 * @throws IllegalArgumentException when the 2 user IDs are the same: a move to the old owner would give each invoker
	 *                                  a numbered name, because the old owner has each name
	 * @throws IllegalStateException    when other writes stop the move of 1 invoker in {@value #MAX_TRIES} tries; the
	 *                                  invokers that moved before it stay with the new owner, and a second call
	 *                                  continues the move
	 */
	@Override
	public void move(String userId, String newOwnerId) {
		if (userId.equals(newOwnerId)) {
			throw new IllegalArgumentException("The new owner of the invokers must not be the OpenCelium user whose"
					+ " invokers move.");
		}
		Map<Boolean, List<InvokerNameRevision>> byNameInUse = invokers.findNameRevisionsOfOwner(userId)
			.stream()
			.collect(Collectors.partitioningBy(invoker -> invokers.nameKeyInUse(newOwnerId, invoker.nameKey())));
		for (InvokerNameRevision invoker : byNameInUse.get(false)) {
			moveOne(invoker, userId, newOwnerId);
		}
		for (InvokerNameRevision invoker : byNameInUse.get(true)) {
			moveOne(invoker, userId, newOwnerId);
		}
		invokers.removeUserEntries(userId);
	}

	/**
	 * Moves 1 invoker, and reads it again after each try that did not move it. An invoker that the old owner does not
	 * own any more, because a parallel call moved it or a delete removed it, needs no further try.
	 */
	private void moveOne(InvokerNameRevision listed, String userId, String newOwnerId) {
		InvokerNameRevision invoker = listed;
		for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
			if (tryMove(invoker, userId, newOwnerId)) {
				return;
			}
			Optional<InvokerNameRevision> again = invokers.findNameRevisionOfOwnerByKey(userId, invoker.key());
			if (again.isEmpty()) {
				return;
			}
			invoker = again.get();
		}
		throw new IllegalStateException("The invoker " + listed.key() + " did not move to the new owner: other writes"
				+ " changed it or took its name in each of " + MAX_TRIES + " tries.");
	}

	/**
	 * @return {@code true} when the invoker moved; {@code false} when the update matched nothing or met a name that
	 *         another write took
	 */
	private boolean tryMove(InvokerNameRevision invoker, String userId, String newOwnerId) {
		try {
			if (!invokers.nameKeyInUse(newOwnerId, invoker.nameKey())) {
				return invokers.moveToOwner(invoker.key(), userId, newOwnerId);
			}
			String name = InvokerNames.lowestFreeNumbered(invoker.name(),
					nameKey -> invokers.nameKeyInUse(newOwnerId, nameKey));
			return invokers.moveToOwnerWithName(invoker.key(), userId, invoker.revision(), newOwnerId, name,
					InvokerNames.nameKey(name));
		}
		catch (DuplicateKeyException duplicate) {
			return false;
		}
	}

}
