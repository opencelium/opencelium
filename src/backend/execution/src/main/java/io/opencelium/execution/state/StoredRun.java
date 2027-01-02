package io.opencelium.execution.state;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/// `crashes` counts the crashes of the process while the run was open. `lastSavedAt` is the last time of the run that the
/// file has, and `null` before the start of its flow.
public record StoredRun(String id, String tenant, int restarts, int crashes, @Nullable Instant lastSavedAt) {
}
