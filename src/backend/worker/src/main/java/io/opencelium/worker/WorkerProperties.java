package io.opencelium.worker;

import java.nio.file.Path;

import org.springframework.core.env.Environment;

import io.opencelium.execution.transport.amqp.AmqpConnectionValues;

record WorkerProperties(String name, Path dataDir, AmqpConnectionValues broker) {

	static WorkerProperties from(Environment environment) {
		throw new UnsupportedOperationException();
	}

}
