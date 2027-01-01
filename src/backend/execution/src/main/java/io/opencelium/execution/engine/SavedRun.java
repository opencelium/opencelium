package io.opencelium.execution.engine;

import java.time.Instant;

import io.opencelium.common.tenant.TenantId;

/// A run that an earlier process saved. `restarts` counts the continuations of the run, with one that starts now.
/// `longestDowntimeEnd` is the last time that the file has of it, or its latest start time before its flow started, plus
/// the longest downtime of its job message.
public record SavedRun(String run, TenantId tenant, int restarts, Instant longestDowntimeEnd) {

}
