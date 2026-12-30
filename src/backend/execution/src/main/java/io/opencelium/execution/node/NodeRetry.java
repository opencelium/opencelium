package io.opencelium.execution.node;

import java.time.Duration;

public record NodeRetry(int maxAttempts, Duration delay) {

}
