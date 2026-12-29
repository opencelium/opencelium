package io.opencelium.core.invoker.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;

@Service
final class InvokerMove implements OwnedResources {

	private final OwnerMove ownerMove;

	InvokerMove(InvokerRepository invokers) {
		this.ownerMove = new OwnerMove("invoker", invokers, InvokerNames.NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
