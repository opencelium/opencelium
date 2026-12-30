package io.opencelium.core.connector.variables;

import java.util.EnumSet;
import java.util.Set;

import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

/// An OpenCelium user with `execute` on a secret cannot read it. Without these rules, that user could send it to an own
/// server or through an own proxy, and read it there.
final class ProtectionRules {

	private static final String HTTPS = "https://";

	private ProtectionRules() {
	}

	static Set<ProtectionRule> brokenBy(ConnectionFields connection, ConnectorGlobalVariable.Secret secret) {
		Set<ProtectionRule> broken = EnumSet.noneOf(ProtectionRule.class);
		if (!connection.tlsCertificateCheck()) {
			broken.add(ProtectionRule.TLS_CERTIFICATE_CHECK);
		}
		if (connection.proxyMode() == ProxyMode.OWN
				&& !connection.acceptedAddresses().stream().allMatch(address -> address.startsWith(HTTPS))) {
			broken.add(ProtectionRule.HTTPS_BEHIND_AN_OWN_PROXY);
		}
		if (!secret.addresses().containsAll(connection.acceptedAddresses())) {
			broken.add(ProtectionRule.ADDRESS_OF_THE_SECRET);
		}
		return broken;
	}

}
