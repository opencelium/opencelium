package io.opencelium.execution.transport;

import com.rabbitmq.client.ConnectionFactory;

/// Breaks the rule "The library of RabbitMQ only in execution.transport.amqp". It is in this package and not with the other
/// samples, because the rule must also hold here.
class RabbitMqSample {

	ConnectionFactory factory() {
		return new ConnectionFactory();
	}

}
