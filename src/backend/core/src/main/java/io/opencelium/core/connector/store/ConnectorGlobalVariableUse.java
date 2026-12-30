package io.opencelium.core.connector.store;

import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.variables.use.GlobalVariableUseInConnectors;
import io.opencelium.core.variables.use.UsingConnectors;

@Component
final class ConnectorGlobalVariableUse implements GlobalVariableUseInConnectors {

	private final ConnectorRepository connectors;

	ConnectorGlobalVariableUse(ConnectorRepository connectors) {
		this.connectors = connectors;
	}

	@Override
	public UsingConnectors connectorsUsing(UserPrincipal sender, String name) {
		return new UsingConnectors(connectors.findReadableUsing(sender.userId(), name),
				Math.toIntExact(connectors.countNotReadableUsing(sender.userId(), name)));
	}

}
