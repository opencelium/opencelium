package io.opencelium.core.workflow.store;

import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.workflow.TriggersOfWorkflows;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.StoredKeys;

@Service
final class WorkflowMove implements OwnedResources {

	private static final NumberedNames NUMBERED = new NumberedNames(WorkflowRules.NAME_MAX_LENGTH,
			StoredKeys::nameKeyOf);

	private final WorkflowRepository workflows;

	private final List<TriggersOfWorkflows> triggers;

	private final OwnerMove ownerMove;

	WorkflowMove(WorkflowRepository workflows, List<TriggersOfWorkflows> triggers) {
		this.workflows = workflows;
		this.triggers = List.copyOf(triggers);
		this.ownerMove = new OwnerMove("workflow", workflows, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		List<String> keys = workflows.findNameRevisionsOfOwner(userId).stream().map(NameRevision::key).toList();
		triggers.forEach(ofAKind -> ofAKind.switchOff(keys));
		ownerMove.move(userId, newOwnerId);
	}

}
