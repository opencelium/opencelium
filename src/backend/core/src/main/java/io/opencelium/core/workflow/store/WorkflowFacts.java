package io.opencelium.core.workflow.store;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.variables.use.GlobalVariableUse;
import io.opencelium.core.variables.use.UsingWorkflows;
import io.opencelium.core.variables.use.WorkflowKeyAccess;

@Component
final class WorkflowFacts implements GlobalVariableUse, WorkflowKeyAccess {

	private final WorkflowRepository workflows;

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
