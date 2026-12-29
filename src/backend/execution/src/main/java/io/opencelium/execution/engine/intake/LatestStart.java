package io.opencelium.execution.engine.intake;

import java.time.InstantSource;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;

final class LatestStart {

	static final ReportedError TOO_LATE = new ReportedError(null, null, "start-too-late", null,
			"The run did not start before its latest start time.");

	private LatestStart() {
	}

	static boolean isOver(JobMessage message, InstantSource clock) {
		return !clock.instant().isBefore(message.startBefore());
	}

}
