package io.opencelium.execution.request;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import io.opencelium.execution.path.InvokerPath;

/**
 * The outcome of 1 request.
 *
 * @param reason     the reason of a failed request; {@code null} when the response has a {@code 2XX} status code, its
 *                   body comes in full in the time limit and is not larger than the size limit, no error condition
 *                   applies, and each value path finds a value
 * @param statusCode the status code of the response of the external system; it is there each time its status line came,
 *                   also with the reason {@link Reason#TIMEOUT} for a body that does not come in full and with
 *                   {@link Reason#TOO_LARGE}; {@code null} when the status line did not come, and with the reason
 *                   {@link Reason#PROXY}, also when the status line of the proxy came, because the status code of an
 *                   outcome belongs to the external system
 * @param values     the text that each value path found, by path, and the text of each optional path that found one,
 *                   for a request without a reason; empty for a failed request and for a request without value paths
 */
public record RequestOutcome(Reason reason, Integer statusCode, Map<InvokerPath, String> values) {

	/** Copies the values, so that the outcome does not change after its constructor. */
	public RequestOutcome {
		// Not Map.copyOf: an OpenCelium user can choose many paths with 1 hash code, and only a HashMap stays fast then.
		values = Collections.unmodifiableMap(new HashMap<>(values));
	}

	/**
	 * An outcome without values: the outcome of a request without value paths, or of a failed request.
	 *
	 * @param reason     the reason of a failed request; {@code null} for a successful request
	 * @param statusCode the status code of the response of the external system, or {@code null}
	 */
	public RequestOutcome(Reason reason, Integer statusCode) {
		this(reason, statusCode, Map.of());
	}

	/** Only the reason, the status code and the number of values: a value can be a credential, for example a token. */
	@Override
	public String toString() {
		return "RequestOutcome[reason=" + reason + ", statusCode=" + statusCode + ", values=" + values.size() + "]";
	}

	/** The reason of a failed request. */
	public enum Reason {

		/**
		 * A value gives a header of the request a character that no header can have, or a value is above a limit, so the
		 * request did not go out. The request client never gives this reason: it refuses such a request with an exception.
		 */
		INCORRECT_VALUE,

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
		ERROR_CONDITION,

		/**
		 * A value path finds no text, number, {@code true} or {@code false} in a {@code 2XX} response with a complete
		 * body and no error condition: it finds an object, an array, null or nothing, or the body is not JSON. Also: the
		 * values that the caller needs have more characters together than the limit.
		 */
		NO_VALUE

	}

}
