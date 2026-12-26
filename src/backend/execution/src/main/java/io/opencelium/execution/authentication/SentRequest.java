package io.opencelium.execution.authentication;

import io.opencelium.execution.request.RequestOutcome;

/**
 * 1 request of the run of the authentication steps, in the order of the run: a request that the run sent, or an
 * authentication step that the run did not send because the request that needs it had a valid kept value for each of
 * its step items. A kept step stands at the place of that step in the order of the step references. A request that a value
 * makes incorrect is also here, as a failed one, but the run did not send it. It holds no value, no header and no body.
 *
 * @param stepId      the ID of the authentication step; {@code null} for the request of the operation
 * @param operationId the ID of the operation of the request: the step ID for an authentication step, and the ID of the
 *                    operation for the request of the operation
 * @param name        the name of the authentication step or of the operation; {@code null} when the invoker gives none
 * @param kept        {@code true} for an authentication step that the run did not send because of the kept values
 * @param reason      the reason of a failed request; {@code null} for a successful request and for a kept step
 * @param statusCode  the status code of the response of the external system; {@code null} when the status line did not
 *                    come, for a request that a value makes incorrect, and for a kept step
 * @param durationMs  the time from the send to the full response in milliseconds, also for a response with a status
 *                    code outside {@code 2XX}; it holds the evaluation of the error conditions of the response;
 *                    {@code null} when no full response came, for a request that a value makes incorrect, and for a
 *                    kept step
 * @param facts       the parts of a failed request that its message can name; {@link RequestFacts#NONE} for a
 *                    successful request and for a kept step
 */
public record SentRequest(String stepId, String operationId, String name, boolean kept, RequestOutcome.Reason reason,
		Integer statusCode, Long durationMs, RequestFacts facts) {

}
