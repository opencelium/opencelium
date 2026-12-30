package io.opencelium.execution.request;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.path.ReceivedResponse;

/**
 * {@code response} is {@code null} when its body did not come in full. With the reason {@code STATUS_CODE}, it is also
 * {@code null} when a proxy that got its credentials can be the author of the response. {@code statusCode} is the one
 * of {@link RequestOutcome}.
 */
public record FullOutcome(RequestOutcome.Reason reason, Integer statusCode, ReceivedResponse response,
		long bodyBytes, @Nullable RetryAfter retryAfter) {

	public FullOutcome(RequestOutcome.Reason reason, Integer statusCode, ReceivedResponse response, long bodyBytes) {
		this(reason, statusCode, response, bodyBytes, null);
	}

	public FullOutcome(RequestOutcome.Reason reason, Integer statusCode, ReceivedResponse response) {
		this(reason, statusCode, response, 0);
	}

}
