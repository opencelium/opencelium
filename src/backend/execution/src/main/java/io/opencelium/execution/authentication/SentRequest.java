package io.opencelium.execution.authentication;

import io.opencelium.execution.request.RequestOutcome;

/**
 * Must hold no value, no header and no body. A step that a kept value made unnecessary ({@code kept}) and a request
 * with an incorrect value did not go out. {@code stepId} is {@code null} for the operation of a connector test.
 */
public record SentRequest(String stepId, String operationId, String name, boolean kept, RequestOutcome.Reason reason,
		Integer statusCode, Long durationMs, RequestFacts facts) {

}
