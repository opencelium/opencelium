package io.opencelium.core.connector.store;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.core.user.OwnedResources;

/**
 * Gives the connectors of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the connectors of the current tenant.
 * <p>
 * Each connector moves with 1 conditional update on its connector key and its old owner, so a connector that moved does
 * not match again, and a second call with the same 2 user IDs moves only the connectors that a stopped call left. The
 * update removes the ACL entry for the new owner, because the owner has the access level {@code admin} without an
 * entry. It also puts the move mark on the connector: the new owner did not give the kept credentials, so without the
 * mark it could send them to an address of its own. The move keeps the values with their secrets, the other ACL
 * entries, the result of the last test, the connector session and the revision number. It gives no access level on the
 * invoker of the connector.
 * <p>
 * The connector names of 1 owner are unique, not case-sensitive. When the new owner has a connector with the name key
 * of a moved connector, the moved connector gets the name with {@code _} and the lowest free number. A new name is a
 * change of the content, so it adds 1 to the revision number. That update also has the condition on the revision number
 * that the move read, so that the numbered form of an old name never replaces a name that a change wrote in between.
 * The unique index of the owner refuses a name that another write took after the lookup; the move then reads the
 * connector again and tries again, up to {@value #MAX_TRIES} tries.
 * <p>
 * Before the first write, the move puts the connectors into 2 groups: the connectors whose name key the new owner does
 * not have at the start of the call, and the others. The first group moves first, so that each of its connectors keeps
 * its name and its revision number, also when a connector of the second group would get a numbered name that is the
 * same as its name. For example, when the new owner has {@code GitHub}, the moved connector {@code GitHub_2} keeps its
 * name, and the moved connector {@code GitHub} gets {@code GitHub_3}. In each group the connectors move in the order of
 * their name keys. Each try examines the name of its connector again, so a connector of the first group whose name
 * another write took in the meantime still gets a numbered name.
 * <p>
 * The removal of the ACL entries for the deleted OpenCelium user comes after the moves, in 1 update for the whole
 * tenant, so that it also reaches the moved connectors and an entry that another request wrote while the connectors
 * moved. It keeps the entry for each OpenCelium user, the entries of other OpenCelium users and each revision number.
 * It can run again without an effect, so the whole call can run again in this order.
 * <p>
 * No read and no write has a condition of the access control: only the delete of an OpenCelium user calls this, and
 * its sender passes the rule "tenant admin", which gives the access level {@code admin} on each connector of the
 * current tenant. The tenant limit of the tenant-document access applies to each of them.
 */
@Service
final class ConnectorMove implements OwnedResources {

	/**
	 * The tries for 1 connector: each update that matches nothing, because another write changed or moved the
	 * connector, and each update that meets a name that another write took, counts.
	 */
	private static final int MAX_TRIES = 10;

	private final ConnectorRepository connectors;

	/** @param connectors the connectors of the current tenant */
	ConnectorMove(ConnectorRepository connectors) {
		this.connectors = connectors;
	}

	/**
	 * @throws IllegalArgumentException when the 2 user IDs are the same: a move to the old owner would give each
	 *                                  connector a numbered name, because the old owner has each name
	 * @throws IllegalStateException    when other writes stop the move of 1 connector in {@value #MAX_TRIES} tries; the
	 *                                  connectors that moved before it stay with the new owner, and a second call
	 *                                  continues the move
	 */
	@Override
	public void move(String userId, String newOwnerId) {
		if (userId.equals(newOwnerId)) {
			throw new IllegalArgumentException("The new owner of the connectors must not be the OpenCelium user whose"
					+ " connectors move.");
		}
		Map<Boolean, List<ConnectorNameRevision>> byNameInUse = connectors.findNameRevisionsOfOwner(userId)
			.stream()
			.collect(Collectors
				.partitioningBy(connector -> connectors.nameKeyInUse(newOwnerId, connector.nameKey())));
		for (ConnectorNameRevision connector : byNameInUse.get(false)) {
			moveOne(connector, userId, newOwnerId);
		}
		for (ConnectorNameRevision connector : byNameInUse.get(true)) {
			moveOne(connector, userId, newOwnerId);
		}
		connectors.removeUserEntries(userId);
	}

	/**
	 * Moves 1 connector, and reads it again after each try that did not move it. A connector that the old owner does
	 * not own any more, because a parallel call moved it or a delete removed it, needs no further try.
	 */
	private void moveOne(ConnectorNameRevision listed, String userId, String newOwnerId) {
		ConnectorNameRevision connector = listed;
		for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
			if (tryMove(connector, userId, newOwnerId)) {
				return;
			}
			Optional<ConnectorNameRevision> again = connectors.findNameRevisionOfOwnerByKey(userId, connector.key());
			if (again.isEmpty()) {
				return;
			}
			connector = again.get();
		}
		throw new IllegalStateException("The connector " + listed.key() + " did not move to the new owner: other writes"
				+ " changed it or took its name in each of " + MAX_TRIES + " tries.");
	}

	/**
	 * @return {@code true} when the connector moved; {@code false} when the update matched nothing or met a name that
	 *         another write took
	 */
	private boolean tryMove(ConnectorNameRevision connector, String userId, String newOwnerId) {
		try {
			if (!connectors.nameKeyInUse(newOwnerId, connector.nameKey())) {
				return connectors.moveToOwner(connector.key(), userId, newOwnerId);
			}
			String name = ConnectorNames.lowestFreeNumbered(connector.name(),
					nameKey -> connectors.nameKeyInUse(newOwnerId, nameKey));
			return connectors.moveToOwnerWithName(connector.key(), userId, connector.revision(), newOwnerId, name,
					ConnectorDocument.nameKeyOf(name));
		}
		catch (DuplicateKeyException duplicate) {
			return false;
		}
	}

}
