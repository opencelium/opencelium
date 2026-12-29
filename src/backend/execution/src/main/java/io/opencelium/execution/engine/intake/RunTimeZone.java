package io.opencelium.execution.engine.intake;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Optional;

import io.opencelium.common.transport.JobMessage;

final class RunTimeZone {

	private RunTimeZone() {
	}

	/**
	 * Core accepts the zone names of its own Java. The Java of the engine can have other ones, for example in a worker
	 * with another version.
	 */
	static Optional<ZoneId> of(JobMessage message) {
		try {
			return Optional.of(ZoneId.of(message.settings().timeZone()));
		}
		catch (DateTimeException _) {
			return Optional.empty();
		}
	}

}
