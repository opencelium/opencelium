package io.opencelium.core.variables.use;

public record GlobalVariableUses(UsingWorkflows workflows, UsingConnectors connectors) {

	public static final GlobalVariableUses NONE = new GlobalVariableUses(UsingWorkflows.NONE, UsingConnectors.NONE);

	public boolean isEmpty() {
		return workflows.isEmpty() && connectors.isEmpty();
	}

	public int hidden() {
		return workflows.hidden() + connectors.hidden();
	}

}
