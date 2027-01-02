package io.opencelium.worker;

import java.time.Clock;
import java.util.Objects;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import io.opencelium.execution.heartbeat.HeartbeatNumber;
import io.opencelium.execution.heartbeat.HeartbeatSender;
import io.opencelium.execution.heartbeat.KeptCoreKey;
import io.opencelium.execution.heartbeat.WorkerStateException;
import io.opencelium.execution.heartbeat.WorkerStateFile;
import io.opencelium.execution.secrets.WorkerKeyFile;
import io.opencelium.execution.secrets.WorkerKeyFileException;
import io.opencelium.execution.secrets.WorkerKeys;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionTimer;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.DataDirectory;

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
	WorkerKeys workerKeys(DataDirectory dataDirectory) {
		try {
			return new WorkerKeyFile(dataDirectory.path()).loadOrCreate();
		}
		catch (WorkerKeyFileException failure) {
			throw new BootstrapPropertyException(DataDirectory.PROPERTY, failure.getMessage(),
					"Give the system user of the worker access to the file, or restore the file from a backup. With a new"
							+ " data directory, the worker makes new keys: it is then a new worker, which an admin must add.",
					failure);
		}
	}

	@Bean
	WorkerStateFile workerStateFile(DataDirectory dataDirectory) {
		try {
			return new WorkerStateFile(dataDirectory.path());
		}
		catch (WorkerStateException failure) {
			throw new BootstrapPropertyException(DataDirectory.PROPERTY, failure.getMessage(),
					"Give the system user of the worker access to the file. Delete a damaged file: the number then comes"
							+ " from the clock of this host, which must not be behind, else core ignores the worker. The"
							+ " worker also keeps the next public key that a core sends.",
					failure);
		}
	}

	@Bean
	KeptCoreKey keptCoreKey(WorkerStateFile state) {
		return new KeptCoreKey(state);
	}

	// The timer closes it on its own thread. A close by Spring would wait for an open try to connect.
	@Bean(destroyMethod = "")
	AmqpConnection brokerConnection(WorkerProperties properties, Environment environment, WorkerKeys keys,
			KeptCoreKey coreKey) {
		return AmqpConnection.ofAWorker(properties.broker(), () -> WorkerProperties.password(environment),
				keys.publicKeys().workerId(), coreKey::read);
	}

	@Bean
	AmqpConnectionTimer brokerConnectionTimer(AmqpConnection connection) {
		return new AmqpConnectionTimer(connection::connect, connection::close, connection::state,
				AmqpConnectionTimer::newThread);
	}

	@Bean
	HeartbeatSender heartbeatSender(WorkerProperties properties, WorkerKeys keys, WorkerStateFile state,
			KeptCoreKey coreKey, AmqpConnection connection) {
		return new HeartbeatSender(properties.name(), version(), keys, new HeartbeatNumber(state, Clock.systemUTC()),
				coreKey, connection::sendHeartbeat, HeartbeatSender::newThread);
	}

	/// The manifest of the jar has the version. A start without a jar has none.
	private static String version() {
		return Objects.requireNonNullElse(WorkerApplication.class.getPackage().getImplementationVersion(), "unknown");
	}

}
