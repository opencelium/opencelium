package io.opencelium.execution.engine.intake;

import java.time.InstantSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;

/**
 * The latest start time of a run, which its job message has. A run whose flow did not start at this time does not start any
 * more, so that old runs do not all start together after a long failure. The run then has 1 error, and no mistake of its
 * workflow replaces this error: a repair of the workflow does not help against a late start.
 */
final class LatestStart {

	/** The error of a run whose flow did not start before its latest start time. */
	static final ReportedError TOO_LATE = new ReportedError(null, null, "start-too-late", null,
			"The run did not start before its latest start time.");

	private LatestStart() {
	}

	/** @return {@code true} at the latest start time of the run and after it */
	static boolean isOver(JobMessage message, InstantSource clock) {
		return !clock.instant().isBefore(message.startBefore());
	}

}
