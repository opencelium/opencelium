package io.opencelium.execution.engine.intake;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Optional;

import io.opencelium.common.transport.JobMessage;

/**
 * Reads the time zone of a run, which only its scripts need. Core accepts the zone names of its own Java, and the Java of
 * the engine can have other ones, for example in a worker with another version.
 */
final class RunTimeZone {

	private RunTimeZone() {
	}

	/** @return empty when the Java of the engine does not know the time zone in the applied settings of the workflow */
	static Optional<ZoneId> of(JobMessage message) {
		try {
			return Optional.of(ZoneId.of(message.settings().timeZone()));
		}
		catch (DateTimeException _) {
			return Optional.empty();
		}
	}

}
