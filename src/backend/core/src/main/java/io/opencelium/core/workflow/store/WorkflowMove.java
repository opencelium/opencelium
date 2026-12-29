package io.opencelium.core.workflow.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.workflow.rules.WorkflowRules;

@Service
final class WorkflowMove implements OwnedResources {

	private static final NumberedNames NUMBERED = new NumberedNames(WorkflowRules.NAME_MAX_LENGTH,
			WorkflowDocument::nameKeyOf);

	private final OwnerMove ownerMove;

	WorkflowMove(WorkflowRepository workflows) {
		this.ownerMove = new OwnerMove("workflow", workflows, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
