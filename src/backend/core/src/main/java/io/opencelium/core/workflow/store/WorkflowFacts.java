package io.opencelium.core.workflow.store;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.variables.use.GlobalVariableUse;
import io.opencelium.core.variables.use.UsingWorkflows;
import io.opencelium.core.variables.use.WorkflowKeyAccess;

/**
 * The facts of the workflows of the current tenant for the feature of the global variables, which asks for them before a
 * write. An OpenCelium user can read the same workflows here as at the endpoints of the workflows: each workflow on which
 * it has the access level {@code view} or higher. No fact holds a node or an owner.
 */
@Component
final class WorkflowFacts implements GlobalVariableUse, WorkflowKeyAccess {

	private final WorkflowRepository workflows;

	/** @param workflows the workflows of the current tenant */
	WorkflowFacts(WorkflowRepository workflows) {
		this.workflows = workflows;
	}

	@Override
	public UsingWorkflows workflowsUsing(UserPrincipal sender, String name, Collection<String> withoutKeys) {
		return new UsingWorkflows(workflows.findReadableUsing(sender.userId(), name, withoutKeys),
				Math.toIntExact(workflows.countNotReadableUsing(sender.userId(), name, withoutKeys)));
	}

	@Override
	public Set<String> keysWithoutAccess(UserPrincipal sender, Collection<String> workflowKeys) {
		Set<String> keys = new HashSet<>(workflowKeys);
		keys.removeAll(workflows.findReadableKeysIn(sender.userId(), workflowKeys));
		return keys;
	}

}
