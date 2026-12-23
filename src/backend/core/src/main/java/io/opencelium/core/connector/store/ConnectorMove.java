package io.opencelium.core.connector.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.connector.shared.FieldRules;
import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;

/**
 * Gives the connectors of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the connectors of the current tenant, with the steps of {@link OwnerMove}.
 * <p>
 * The update that moves a connector also puts the move mark on it: the new owner did not give the kept credentials, so
 * without the mark it could send them to an address of its own. A moved connector keeps the values with their secrets,
 * the other ACL entries, the result of the last test, the connector session and, unless it gets a new name, its
 * revision number. The move gives no access level on the invoker of the connector.
 */
@Service
final class ConnectorMove implements OwnedResources {

	/** The rule for a connector name that the new owner uses already. */
	private static final NumberedNames NUMBERED = new NumberedNames(FieldRules.NAME_MAX_LENGTH,
			ConnectorDocument::nameKeyOf);

	private final OwnerMove ownerMove;

	/** @param connectors the connectors of the current tenant */
	ConnectorMove(ConnectorRepository connectors) {
		this.ownerMove = new OwnerMove("connector", connectors, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
