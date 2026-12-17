package io.opencelium.execution.request;

/**
 * The outcome of 1 request.
 *
 * @param reason     the reason of a failed request; {@code null} when the response has a {@code 2XX} status code and
 *                   its body comes in full in the time limit and is not larger than the size limit
 * @param statusCode the status code of the response of the external system; it is there each time its status line came,
 *                   also with the reason {@link Reason#TIMEOUT} for a body that does not come in full and with
 *                   {@link Reason#TOO_LARGE}; {@code null} when the status line did not come, and with the reason
 *                   {@link Reason#PROXY}, also when the status line of the proxy came, because the status code of an
 *                   outcome belongs to the external system
 */
public record RequestOutcome(Reason reason, Integer statusCode) {

	/** The reason of a failed request. */
	public enum Reason {

		/** The request client cannot connect to the proxy, or the proxy refuses the request. */
		PROXY,

		/** The request client cannot connect to the host. */
		NO_CONNECTION,

		/** The TLS connection fails. */
		TLS,

		/** The status code is outside {@code 2XX}, also a redirect. */
		STATUS_CODE,

		/** The full response does not come in the time limit. */
		TIMEOUT,

		/** The response body is larger than the size limit. */
		TOO_LARGE,

		/** An error condition of the operation applies. */
		ERROR_CONDITION

	}

}
