package io.opencelium.execution.transport.amqp;

import org.jspecify.annotations.Nullable;

/// The CA certificates are PEM text. Without them, the connection trusts the CA certificates of Java.
public record AmqpConnectionValues(String host, @Nullable Integer port, String virtualHost, @Nullable String username,
		boolean tls, @Nullable String caCertificates) {

	public AmqpConnectionValues(String host, int port, String virtualHost, @Nullable String username) {
		this(host, port, virtualHost, username, false, null);
	}

	int portOrDefault() {
		throw new UnsupportedOperationException();
	}

}
