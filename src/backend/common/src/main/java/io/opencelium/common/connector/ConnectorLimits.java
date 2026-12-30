package io.opencelium.common.connector;

import org.jspecify.annotations.Nullable;

public record ConnectorLimits(@Nullable Integer maxParallelRequests, @Nullable Pace pace) {

	public record Pace(int requests, int seconds) {

	}

}
