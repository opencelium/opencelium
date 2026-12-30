package io.opencelium.core.connector.variables;

import java.util.Collection;
import java.util.List;

import io.opencelium.core.proxy.ProxyMode;

public record ConnectionFields(boolean tlsCertificateCheck, ProxyMode proxyMode, Collection<String> acceptedAddresses) {

	public ConnectionFields {
		acceptedAddresses = List.copyOf(acceptedAddresses);
	}

	/// Without the addresses: a log line can show the text of a record.
	@Override
	public String toString() {
		return "ConnectionFields[tlsCertificateCheck=" + tlsCertificateCheck + ", proxyMode=" + proxyMode + "]";
	}

}
