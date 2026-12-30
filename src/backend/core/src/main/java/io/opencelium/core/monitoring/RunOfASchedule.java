package io.opencelium.core.monitoring;

import java.time.Instant;

public record RunOfASchedule(String run, Instant requestedAt, RunState state) {

}
