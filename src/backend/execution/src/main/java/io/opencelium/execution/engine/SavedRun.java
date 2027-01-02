package io.opencelium.execution.engine;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ReportedError;

/// A run that an earlier process saved. `restarts` counts the continuations of the run, with one that starts now.
/// `longestDowntimeEnd` is the last time that the file has of it, or its latest start time before its flow started, plus
/// the longest downtime of its job message. `reason` is only there after too many crashes.
public record SavedRun(String run, TenantId tenant, int restarts, Instant longestDowntimeEnd,
		@Nullable ReportedError reason) {

}
