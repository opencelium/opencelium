package io.opencelium.core.connector.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.connector.shared.FieldRules;
import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;

@Service
final class ConnectorMove implements OwnedResources {

	private static final NumberedNames NUMBERED = new NumberedNames(FieldRules.NAME_MAX_LENGTH,
			ConnectorDocument::nameKeyOf);

	private final OwnerMove ownerMove;

	ConnectorMove(ConnectorRepository connectors) {
		this.ownerMove = new OwnerMove("connector", connectors, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
