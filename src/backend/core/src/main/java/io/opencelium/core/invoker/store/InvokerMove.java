package io.opencelium.core.invoker.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;

/**
 * Gives the invokers of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the invokers of the current tenant, with the steps of {@link OwnerMove}.
 * <p>
 * A moved invoker keeps its parts, its other ACL entries and, unless it gets a new name, its revision number. The icon
 * of an invoker belongs to its invoker key, so it stays with the invoker. A moved invoker whose name the new owner has
 * already gets a numbered name in the document and in its parts, as an upload gives it.
 */
@Service
final class InvokerMove implements OwnedResources {

	private final OwnerMove ownerMove;

	/** @param invokers the invokers of the current tenant */
	InvokerMove(InvokerRepository invokers) {
		this.ownerMove = new OwnerMove("invoker", invokers, InvokerNames.NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
