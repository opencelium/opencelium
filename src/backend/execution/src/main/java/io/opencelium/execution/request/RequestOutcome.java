package io.opencelium.execution.request;

/**
 * The outcome of 1 request.
 *
 * @param reason     the reason of a failed request; {@code null} when the response has a {@code 2XX} status code
 * @param statusCode the status code of the response; {@code null} when no response came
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
