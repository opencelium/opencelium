package io.opencelium.core.workers.broker;

import org.jspecify.annotations.Nullable;

/// The state is `connected` or the cause without a connection. The warning is `null` without a warning.
public record BrokerStatus(String state, @Nullable String warning) {

}
