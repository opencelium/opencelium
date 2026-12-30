package io.opencelium.common.connector;

import org.jspecify.annotations.Nullable;

/// Core stores this value: after a rename of a component, core does not find it in a stored connector.
public record ConnectorLimits(@Nullable Integer maxParallelRequests, @Nullable Pace pace) {

	public static final int MIN_NUMBER = 1;

	public static final int MAX_PARALLEL_REQUESTS = 100;

	public ConnectorLimits {
		if (maxParallelRequests == null && pace == null) {
			throw new IllegalArgumentException("The limits of a connector have no field.");
		}
		if (maxParallelRequests != null) {
			requireInLimits("maxParallelRequests", maxParallelRequests, MAX_PARALLEL_REQUESTS);
		}
	}

	private static void requireInLimits(String field, int number, int max) {
		if (number < MIN_NUMBER || number > max) {
			throw new IllegalArgumentException("The field " + field + " of the limits of a connector is not from "
					+ MIN_NUMBER + " to " + max + ".");
		}
	}

	public record Pace(int requests, int seconds) {

		public static final int MAX_REQUESTS = 10_000;

		public static final int MAX_SECONDS = 3_600;

		public Pace {
			requireInLimits("pace.requests", requests, MAX_REQUESTS);
			requireInLimits("pace.seconds", seconds, MAX_SECONDS);
		}

	}

}
