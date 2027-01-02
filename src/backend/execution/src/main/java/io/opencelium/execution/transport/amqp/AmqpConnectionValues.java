package io.opencelium.execution.transport.amqp;

import java.util.Objects;

import com.rabbitmq.client.ConnectionFactory;
import org.jspecify.annotations.Nullable;

/// The CA certificates are PEM text. Without them, the connection trusts the CA certificates of Java.
public record AmqpConnectionValues(String host, @Nullable Integer port, String virtualHost, @Nullable String username,
		boolean tls, @Nullable String caCertificates) {

	public static final String DEFAULT_VIRTUAL_HOST = "/";

	public static final boolean DEFAULT_TLS = true;

	public static int defaultPort(boolean tls) {
		return ConnectionFactory.portOrDefault(ConnectionFactory.USE_DEFAULT_PORT, tls);
	}

	int portOrDefault() {
		return Objects.requireNonNullElseGet(port, () -> defaultPort(tls));
	}

}
