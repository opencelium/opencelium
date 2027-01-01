package io.opencelium.execution.state;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/// All that the file has of 1 run, with the steps in the order of their numbers. `startedAt` is `null` before the start
/// of its flow. The job message and the values are encrypted.
public record SavedState(byte[] jobMessage, @Nullable Instant startedAt, int restarts, Duration usedRunTime,
		List<SavedStep> steps, Set<List<Round>> endedRounds) {

	/// Without the bytes: a log line can show the text of a record.
	@Override
	public String toString() {
		return "SavedState[startedAt=" + startedAt + ", restarts=" + restarts + "]";
	}

}
