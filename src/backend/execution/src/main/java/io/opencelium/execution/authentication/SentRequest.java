package io.opencelium.execution.authentication;

import io.opencelium.execution.request.RequestOutcome;

/**
 * 1 request that the run of the authentication steps sent. It holds no value, no header and no body.
 *
 * @param stepId     the ID of the authentication step; {@code null} for the request of the operation
 * @param reason     the reason of a failed request; {@code null} for a successful request
 * @param statusCode the status code of the response of the external system; {@code null} when the status line did not
 *                   come
 */
public record SentRequest(String stepId, RequestOutcome.Reason reason, Integer statusCode) {

}
