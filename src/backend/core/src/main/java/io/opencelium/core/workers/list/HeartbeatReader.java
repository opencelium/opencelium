package io.opencelium.core.workers.list;

import java.util.function.Consumer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.core.workers.broker.HeartbeatListener;
import io.opencelium.execution.secrets.HeartbeatCheck;

final class HeartbeatReader implements HeartbeatListener {

	private static final Log log = LogFactory.getLog(HeartbeatReader.class);

	private final Consumer<Heartbeat> workers;

	private volatile boolean failing;

	HeartbeatReader(Consumer<Heartbeat> workers) {
		this.workers = workers;
	}

	/// Catches each failure: else the heartbeat gets no ack, after some of these the broker gives no more, and the library
	/// of the broker writes the text of the exception into the log.
	@Override
	public void read(byte[] message) {
		try {
			HeartbeatCheck.heartbeatIn(message).ifPresent(heartbeat -> {
				workers.accept(heartbeat);
				failing = false;
			});
		}
		catch (RuntimeException | Error failure) {
			if (!failing) {
				failing = true;
				// Only the class: the text of the exception can hold a value of the database.
				log.warn("Core could not keep a heartbeat because of an exception of the class "
						+ failure.getClass().getName() + ". The next heartbeat of the worker tries it again.");
			}
		}
	}

}
