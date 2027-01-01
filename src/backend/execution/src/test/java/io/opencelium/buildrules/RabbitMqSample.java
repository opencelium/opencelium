package io.opencelium.buildrules;

import java.io.IOException;
import java.util.concurrent.TimeoutException;

import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

/// Breaks the rule "The library of RabbitMQ only in execution.transport.amqp": a second connection, with the default login.
class RabbitMqSample {

	Connection connect() throws IOException, TimeoutException {
		return new ConnectionFactory().newConnection();
	}

}
