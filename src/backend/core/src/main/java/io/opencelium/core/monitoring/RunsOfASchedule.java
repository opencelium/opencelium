package io.opencelium.core.monitoring;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// `lastRun` is null when the schedule has no run that core can read.
public record RunsOfASchedule(@Nullable RunOfATrigger lastRun, int failedInSequence) {

	public static final int MOST_EXAMINED_RUNS = 100;

	public static final RunsOfASchedule NONE = new RunsOfASchedule(null, 0);

	/// The states must be the calculated ones: the database does not hold an end that only the time gives.
	public static RunsOfASchedule of(List<RunOfATrigger> newestFirst) {
		if (newestFirst.isEmpty()) {
			return NONE;
		}
		long failed = newestFirst.stream()
			.map(RunOfATrigger::state)
			.takeWhile(state -> state != RunState.COMPLETED)
			.filter(state -> state == RunState.FAILED)
			.count();
		return new RunsOfASchedule(newestFirst.getFirst(), Math.toIntExact(failed));
	}

}
