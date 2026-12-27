package io.opencelium.execution.request;

import io.opencelium.execution.path.ReceivedResponse;

/**
 * The outcome of 1 request whose caller gets the full response.
 *
 * @param reason     the reason of a failed request; {@code null} for a {@code 2XX} response that came in full
 * @param statusCode the status code of the external system; {@code null} when its status line did not come, and with the
 *                   reason {@link RequestOutcome.Reason#PROXY}
 * @param response   the full response, also with the reason {@link RequestOutcome.Reason#STATUS_CODE}; {@code null} when
 *                   no response of the external system came, and when its body did not come in full for any reason: the
 *                   time limit, the size limit or a connection that breaks. It is also {@code null} for a status code
 *                   outside {@code 2XX} to an {@code http} request with proxy credentials, because the proxy can be its
 *                   author. A status code outside {@code 2XX} then still gives
 *                   {@link RequestOutcome.Reason#STATUS_CODE}
 * @param bodyBytes  the number of bytes of the body as the size limit counts them; 0 without a response. The text of the
 *                   body can have another number, because its charset can be another one than UTF-8.
 */
public record FullOutcome(RequestOutcome.Reason reason, Integer statusCode, ReceivedResponse response,
		long bodyBytes) {

	/** The outcome of a failed request whose response did not come in full. */
	public FullOutcome(RequestOutcome.Reason reason, Integer statusCode, ReceivedResponse response) {
		this(reason, statusCode, response, 0);
	}

}
