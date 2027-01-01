package io.opencelium.execution.state;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/// `loopRounds` is the number of the rounds of a LOOP that has its list. `openRequest` tells that the node can have a
/// request that the next process must not send again.
public record SavedStep(long number, String alias, List<Round> rounds, Instant startedAt,
		@Nullable Integer loopRounds, boolean openRequest, SavedProgress progress, @Nullable SavedEnd end,
		List<SavedValue> values) {
}
