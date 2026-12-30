package io.opencelium.core.monitoring;

import java.time.Instant;

public record RunOfATrigger(String run, Instant requestedAt, RunState state) {

}
