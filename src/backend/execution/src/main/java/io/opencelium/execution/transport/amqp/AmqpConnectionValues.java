package io.opencelium.execution.transport.amqp;

import org.jspecify.annotations.Nullable;

public record AmqpConnectionValues(String host, int port, String virtualHost, @Nullable String username) {

}
