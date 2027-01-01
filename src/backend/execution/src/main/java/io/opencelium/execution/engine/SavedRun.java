package io.opencelium.execution.engine;

import java.time.Instant;

import io.opencelium.common.tenant.TenantId;

/// A run that an earlier process saved. `restarts` counts the continuations of the run, with one that starts now.
/// `lastSavedAt` is the last time that the file has of it, and its latest start time before its flow started.
public record SavedRun(String run, TenantId tenant, int restarts, Instant lastSavedAt) {

}
