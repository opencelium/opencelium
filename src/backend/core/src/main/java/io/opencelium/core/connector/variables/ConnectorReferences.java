package io.opencelium.core.connector.variables;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;

@Service
public final class ConnectorReferences {

	private final ConnectorGlobalVariables variables;

	public ConnectorReferences(ConnectorGlobalVariables variables) {
		this.variables = variables;
	}

	/// `texts` has each text of the connector after the request by item name, also a default value of the invoker and a
	/// new protected value.
	public FillResult fill(UserPrincipal sender, List<InvokerItem> items, Map<String, String> texts) {
		throw new UnsupportedOperationException();
	}

}
