package io.opencelium.core.connector.variables;

import java.util.Set;

import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

final class ProtectionRules {

	private ProtectionRules() {
	}

	static Set<ProtectionRule> brokenBy(ConnectionFields connection, ConnectorGlobalVariable.Secret secret) {
		throw new UnsupportedOperationException();
	}

}
