package io.opencelium.core.variables.use;

import java.util.Collection;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;

@Service
public final class GlobalVariableUseCheck {

	private final GlobalVariableUse workflows;

	private final GlobalVariableUseInConnectors connectors;

	GlobalVariableUseCheck(GlobalVariableUse workflows, GlobalVariableUseInConnectors connectors) {
		this.workflows = workflows;
		this.connectors = connectors;
	}

	public GlobalVariableUses usesOf(UserPrincipal sender, String name, Collection<String> withoutWorkflowKeys) {
		return new GlobalVariableUses(workflows.workflowsUsing(sender, name, withoutWorkflowKeys),
				connectors.connectorsUsing(sender, name));
	}

}
