package io.opencelium.core.monitoring;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.RequestCounts;

public record NodeRequests(long total, long done, long failed) {

	private static final NodeRequests NONE = new NodeRequests(0, 0, 0);

	/** {@code null} without an execution that has numbers of requests. */
	public static @Nullable NodeRequests sum(@Nullable NodeRequests before, @Nullable RequestCounts more) {
		if (more == null) {
			return before;
		}
		NodeRequests sum = before == null ? NONE : before;
		return new NodeRequests(sum.total + more.total(), sum.done + more.done(), sum.failed + more.failed());
	}

}
