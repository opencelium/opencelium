package io.opencelium.execution.transport.amqp;

import java.util.Objects;

import com.rabbitmq.client.ConnectionFactory;
import org.jspecify.annotations.Nullable;

/// The CA certificates are PEM text. Without them, the connection trusts the CA certificates of Java.
public record AmqpConnectionValues(String host, @Nullable Integer port, String virtualHost, @Nullable String username,
		boolean tls, @Nullable String caCertificates) {

	int portOrDefault() {
		return ConnectionFactory.portOrDefault(Objects.requireNonNullElse(port, ConnectionFactory.USE_DEFAULT_PORT), tls);
	}

}
