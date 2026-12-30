package io.opencelium.core.monitoring;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// `lastRun` is null when the schedule has no run.
public record RunsOfASchedule(@Nullable RunOfASchedule lastRun, int failedInSequence) {

	/// The states must be the calculated ones: the database does not hold an end that only the time gives.
	static RunsOfASchedule of(List<RunOfASchedule> newestFirst) {
		throw new UnsupportedOperationException();
	}

}
