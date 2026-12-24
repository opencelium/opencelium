package io.opencelium.core.workflow.store;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.workflow.rules.WorkflowRules;

/**
 * Gives the workflows of a deleted OpenCelium user to a new owner, and removes the ACL entries for the deleted
 * OpenCelium user from the workflows of the current tenant, with the steps of {@link OwnerMove}.
 * <p>
 * A moved workflow keeps its description, its settings, its draft, its other ACL entries and, unless it gets a new name,
 * its revision number. The move examines no node. When the new owner cannot use the connector of a node, a read of the
 * workflow gives a warning for the node.
 */
@Service
final class WorkflowMove implements OwnedResources {

	/** The rule for a workflow name that the new owner uses already. */
	private static final NumberedNames NUMBERED = new NumberedNames(WorkflowRules.NAME_MAX_LENGTH,
			WorkflowDocument::nameKeyOf);

	private final OwnerMove ownerMove;

	/** @param workflows the workflows of the current tenant */
	WorkflowMove(WorkflowRepository workflows) {
		this.ownerMove = new OwnerMove("workflow", workflows, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
