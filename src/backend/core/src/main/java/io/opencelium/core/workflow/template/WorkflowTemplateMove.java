package io.opencelium.core.workflow.template;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.StoredKeys;

@Service
final class WorkflowTemplateMove implements OwnedResources {

	private static final NumberedNames NUMBERED = new NumberedNames(WorkflowRules.NAME_MAX_LENGTH,
			StoredKeys::nameKeyOf);

	private final OwnerMove ownerMove;

	WorkflowTemplateMove(WorkflowTemplateRepository templates) {
		this.ownerMove = new OwnerMove("workflow template", templates, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		ownerMove.move(userId, newOwnerId);
	}

}
