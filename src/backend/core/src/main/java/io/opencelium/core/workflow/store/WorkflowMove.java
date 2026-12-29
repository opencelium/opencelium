package io.opencelium.core.workflow.store;

import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.share.move.NumberedNames;
import io.opencelium.core.share.move.OwnerMove;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.workflow.SchedulesOfWorkflows;
import io.opencelium.core.workflow.rules.WorkflowRules;

@Service
final class WorkflowMove implements OwnedResources {

	private static final NumberedNames NUMBERED = new NumberedNames(WorkflowRules.NAME_MAX_LENGTH,
			WorkflowDocument::nameKeyOf);

	private final WorkflowRepository workflows;

	private final SchedulesOfWorkflows schedules;

	private final OwnerMove ownerMove;

	WorkflowMove(WorkflowRepository workflows, SchedulesOfWorkflows schedules) {
		this.workflows = workflows;
		this.schedules = schedules;
		this.ownerMove = new OwnerMove("workflow", workflows, NUMBERED);
	}

	@Override
	public void move(String userId, String newOwnerId) {
		List<String> keys = workflows.findNameRevisionsOfOwner(userId).stream().map(NameRevision::key).toList();
		schedules.switchOff(keys);
		ownerMove.move(userId, newOwnerId);
	}

}
