package io.opencelium.worker;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionTimer;

@Configuration(proxyBeanMethods = false)
class WorkerConfig {

	@Bean
	WorkerProperties workerProperties(Environment environment) {
		return WorkerProperties.from(environment);
	}

	@Bean
	DataDirectory dataDirectory(WorkerProperties properties) {
		return DataDirectory.prepare(properties.dataDir());
	}

	@Bean
	AmqpConnectionTimer brokerConnectionTimer(WorkerProperties properties, Environment environment) {
		var connection = new AmqpConnection(properties.broker(), () -> WorkerProperties.password(environment));
		return new AmqpConnectionTimer(connection::connect, connection::close, connection::state,
				AmqpConnectionTimer::newThread);
	}

}
