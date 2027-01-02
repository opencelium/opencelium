package io.opencelium.worker;

import java.time.Clock;
import java.util.Objects;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import io.opencelium.execution.heartbeat.HeartbeatNumber;
import io.opencelium.execution.heartbeat.HeartbeatSender;
import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.secrets.WorkerKeyFile;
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

	// The timer closes it on its own thread. A close by Spring would wait for an open try to connect.
	@Bean(destroyMethod = "")
	AmqpConnection brokerConnection(WorkerProperties properties, Environment environment) {
		return new AmqpConnection(properties.broker(), () -> WorkerProperties.password(environment));
	}

	@Bean
	AmqpConnectionTimer brokerConnectionTimer(AmqpConnection connection) {
		return new AmqpConnectionTimer(connection::connect, connection::close, connection::state,
				AmqpConnectionTimer::newThread);
	}

	@Bean
	HeartbeatSender heartbeatSender(WorkerProperties properties, DataDirectory dataDirectory,
			AmqpConnection connection) {
		return new HeartbeatSender(properties.name(), version(),
				new WorkerKeyFile(dataDirectory.path()).loadOrCreate(),
				new HeartbeatNumber(dataDirectory.path(), Clock.systemUTC()), connection::sendHeartbeat,
				HeartbeatSender::newThread);
	}

	/// The manifest of the jar has the version. A start without a jar has none.
	private static String version() {
		return Objects.requireNonNullElse(WorkerApplication.class.getPackage().getImplementationVersion(), "unknown");
	}

}
